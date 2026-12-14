package com.example.platform.chat.service.file;

import com.example.platform.chat.domain.ChatError;
import com.example.platform.chat.domain.ChatFailure;
import com.example.platform.chat.domain.ChatInputs;
import com.twelvemonkeys.imageio.metadata.CompoundDirectory;
import com.twelvemonkeys.imageio.metadata.jpeg.JPEG;
import com.twelvemonkeys.imageio.metadata.jpeg.JPEGSegmentUtil;
import com.twelvemonkeys.imageio.metadata.tiff.TIFF;
import com.twelvemonkeys.imageio.metadata.tiff.TIFFReader;
import java.awt.RenderingHints;
import java.awt.geom.AffineTransform;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import javax.imageio.ImageIO;
import javax.imageio.stream.MemoryCacheImageInputStream;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

final class ChatImageProcessor {
    enum Purpose { UPLOAD_PREVIEW, GENERATED_PREVIEW, MODEL_INPUT }

    private static final Logger LOG = LoggerFactory.getLogger(ChatImageProcessor.class);
    private static final long DECODE_PIXELS = 16_000_000;
    // Subsampling limits the output, but a decoder can still read full source rows.
    // At 16 bits per RGBA channel this bounds one PNG row to 256 KiB.
    private static final int MAX_SOURCE_EDGE = 32_768;
    // Allow enough space for PNG framing even for incompressible RGBA pixels.
    private static final int FALLBACK_EDGE = 1024;
    private static final int PREVIEW_EDGE = 640;
    private static final int MODEL_DECODE_WAIT_SECONDS = 2;
    private final Semaphore decoders;

    ChatImageProcessor(int slots) {
        decoders = new Semaphore(slots, true);
    }

    // Bound decoded memory through source subsampling. Re-encode model input without EXIF.
    byte[] process(byte[] data, String mime, Purpose purpose) {
        boolean forModel = purpose == Purpose.MODEL_INPUT;
        int waitSeconds = purpose == Purpose.UPLOAD_PREVIEW ? 0 : MODEL_DECODE_WAIT_SECONDS;
        // Do not queue uploads ahead of accepted runs. A zero timeout still honors fairness.
        try {
            if (!decoders.tryAcquire(waitSeconds, TimeUnit.SECONDS)) {
                throw new ChatFailure(ChatError.SYSTEM_BUSY);
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new ChatFailure(ChatError.DEPENDENCY_UNAVAILABLE);
        }
        try (var stream = new MemoryCacheImageInputStream(new ByteArrayInputStream(data))) {
            var reader = ImageIO.getImageReadersByMIMEType(mime).next();
            try {
                if (!reader.getOriginatingProvider().canDecodeInput(stream)) throw invalid("image_content");
                reader.setInput(stream, true, true);
                int width = reader.getWidth(0);
                int height = reader.getHeight(0);
                if (width > MAX_SOURCE_EDGE || height > MAX_SOURCE_EDGE) throw invalid("image_dimensions");
                // Phone originals can exceed 16 MP. Subsample during decoding, preserving the stored original.
                int sample = 1;
                while (((width + (long) sample - 1) / sample) * ((height + (long) sample - 1) / sample) > DECODE_PIXELS) {
                    sample++;
                }
                var parameters = reader.getDefaultReadParam();
                parameters.setSourceSubsampling(sample, sample, 0, 0);
                BufferedImage decoded = oriented(reader.read(0, parameters), orientation(data, mime));
                var out = new ByteArrayOutputStream();
                // Preview and model input use the first frame. Keep the original in private storage.
                String format = forModel && mime.equals("image/jpeg") ? "jpeg" : "png";
                // Only downscale model input if re-encoding would exceed the upload limit.
                if (forModel && ImageIO.write(decoded, format, out) && out.size() <= ChatInputs.IMAGE_LIMIT) {
                    return out.toByteArray();
                }
                out.reset();
                int type = format.equals("jpeg") ? BufferedImage.TYPE_INT_RGB : BufferedImage.TYPE_INT_ARGB;
                var resized = scaled(decoded, forModel ? FALLBACK_EDGE : PREVIEW_EDGE, type);
                if (!ImageIO.write(resized, format, out) || out.size() > ChatInputs.IMAGE_LIMIT) throw new ChatFailure(ChatError.UNSUPPORTED_FILE);
                return out.toByteArray();
            } finally {
                reader.dispose();
            }
        } catch (IOException | IllegalArgumentException e) {
            throw invalid("image_decode");
        } finally {
            decoders.release();
        }
    }

    private static int orientation(byte[] data, String mime) {
        if (!mime.equals("image/jpeg")) return 1;
        try (var input = new MemoryCacheImageInputStream(new ByteArrayInputStream(data))) {
            for (var segment : JPEGSegmentUtil.readSegments(input, JPEG.APP1, "Exif")) {
                var payload = segment.data();
                payload.skipNBytes(1); // The second NUL in the Exif identifier precedes the TIFF header.
                try (var exif = new MemoryCacheImageInputStream(payload)) {
                    var directories = (CompoundDirectory) new TIFFReader().read(exif);
                    if (directories.directoryCount() == 0) return 1;
                    var entry = directories.getDirectory(0).getEntryById(TIFF.TAG_ORIENTATION);
                    if (entry != null && entry.getValue() instanceof Number value) return value.intValue();
                }
            }
        } catch (IOException | IllegalArgumentException e) {
            // Optional, damaged EXIF must not prevent decoding an otherwise valid image.
            LOG.warn("chat_image_orientation_ignored error={}", e.getClass().getSimpleName());
        }
        return 1;
    }

    private static BufferedImage oriented(BufferedImage source, int orientation) {
        int width = source.getWidth();
        int height = source.getHeight();
        var transform = switch (orientation) {
            case 2 -> new AffineTransform(-1, 0, 0, 1, width, 0);
            case 3 -> new AffineTransform(-1, 0, 0, -1, width, height);
            case 4 -> new AffineTransform(1, 0, 0, -1, 0, height);
            case 5 -> new AffineTransform(0, 1, 1, 0, 0, 0);
            case 6 -> new AffineTransform(0, 1, -1, 0, height, 0);
            case 7 -> new AffineTransform(0, -1, -1, 0, height, width);
            case 8 -> new AffineTransform(0, -1, 1, 0, 0, width);
            default -> null;
        };
        if (transform == null) return source;
        var result = new BufferedImage(orientation >= 5 ? height : width, orientation >= 5 ? width : height,
                source.getColorModel().hasAlpha() ? BufferedImage.TYPE_INT_ARGB : BufferedImage.TYPE_INT_RGB);
        var graphics = result.createGraphics();
        try {
            graphics.drawImage(source, transform, null);
        } finally {
            graphics.dispose();
        }
        return result;
    }

    private static BufferedImage scaled(BufferedImage source, int edge, int type) {
        int width = source.getWidth();
        int height = source.getHeight();
        double scale = Math.min(1, (double) edge / Math.max(width, height));
        var result = new BufferedImage(Math.max(1, (int) Math.round(width * scale)),
                Math.max(1, (int) Math.round(height * scale)), type);
        var graphics = result.createGraphics();
        try {
            graphics.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR);
            graphics.drawImage(source, 0, 0, result.getWidth(), result.getHeight(), null);
        } finally {
            graphics.dispose();
        }
        return result;
    }

    private static ChatFailure invalid(String reason) {
        LOG.warn("chat_file_rejected reason={}", reason);
        return new ChatFailure(ChatError.UNSUPPORTED_FILE);
    }
}
