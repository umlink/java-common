package com.example.platform.chat.service;

import com.example.platform.chat.config.ChatCatalog;
import com.example.platform.chat.config.ChatSettings;
import com.example.platform.chat.domain.ChatError;
import com.example.platform.chat.domain.ChatFailure;
import com.example.platform.chat.domain.ChatFileType;
import com.example.platform.chat.domain.ChatIdentity;
import com.example.platform.chat.domain.ChatInputs.FileInfo;
import com.example.platform.chat.domain.ChatInputs.Stored;
import com.example.platform.chat.mapper.ChatInputMapper;
import com.twelvemonkeys.imageio.metadata.CompoundDirectory;
import com.twelvemonkeys.imageio.metadata.jpeg.JPEG;
import com.twelvemonkeys.imageio.metadata.jpeg.JPEGSegmentUtil;
import com.twelvemonkeys.imageio.metadata.tiff.TIFF;
import com.twelvemonkeys.imageio.metadata.tiff.TIFFReader;
import jakarta.annotation.PostConstruct;
import jakarta.annotation.PreDestroy;
import java.awt.RenderingHints;
import java.awt.geom.AffineTransform;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Executors;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import javax.imageio.ImageIO;
import javax.imageio.stream.MemoryCacheImageInputStream;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Service;

@Service
@Profile("chat")
public class ChatFiles {
    private static final Logger LOG = LoggerFactory.getLogger(ChatFiles.class);
    private static final int MIB = 1024 * 1024;
    static final int IMAGE_LIMIT = 5 * MIB;
    private static final long DECODE_PIXELS = 16_000_000;
    private static final int DOCUMENT_LIMIT = 5 * MIB;
    private static final int TEXT_LIMIT = 64 * 1024;
    // Even an uncompressible 8-bit RGBA image at this size leaves room for PNG framing.
    private static final int FALLBACK_EDGE = 1024;
    private static final int PREVIEW_EDGE = 640;
    private static final int MODEL_DECODE_WAIT_SECONDS = 2;
    private final Semaphore decoders;
    private final Semaphore uploads;
    private final ChatInputMapper mapper;
    private final ChatCatalog catalog;
    private final ChatModels models;
    private final PrivateObjects objects;
    private final ChatRedis redis;
    private final java.util.concurrent.ScheduledExecutorService cleaner =
            Executors.newSingleThreadScheduledExecutor(Thread.ofPlatform().daemon().name("chat-files").factory());

    public ChatFiles(ChatInputMapper mapper, ChatCatalog catalog, PrivateObjects objects, ChatRedis redis,
                     ChatModels models, ChatSettings settings) {
        decoders = new Semaphore(settings.imageDecoders(), true);
        uploads = new Semaphore(settings.uploadSlots());
        this.models = models;
        this.mapper = mapper;
        this.catalog = catalog;
        this.objects = objects;
        this.redis = redis;
    }

    public FileInfo upload(String owner, String name, String type, InputStream stream) {
        if (catalog.storage() == null) throw new ChatFailure(ChatError.UNSUPPORTED_FILE);
        redis.limitUploads(owner);
        if (name == null || name.length() > 160 || name.contains("/") || name.contains("\\")
                || name.codePoints().anyMatch(Character::isISOControl)) throw invalid();
        var format = ChatFileType.of(name);
        // Photo-library exports can retain the source MIME after transcoding. Decode images to verify their content.
        if (format.kind() != ChatFileType.Kind.IMAGE && !ChatFileContent.acceptsMime(format, type)) {
            throw invalid("declared_mime");
        }
        if (models.list(false).stream().noneMatch(m -> m.fileTypes().supports(format))) throw invalid("model_capability");
        if (!uploads.tryAcquire()) throw new ChatFailure(ChatError.SYSTEM_BUSY);
        try {
            return store(owner, name, type, stream, format);
        } finally {
            uploads.release();
        }
    }

    private FileInfo store(String owner, String name, String type, InputStream stream, ChatFileType format) {
        byte[] data;
        byte[] preview = null;
        try {
            int limit = switch (format.kind()) {
                case IMAGE -> IMAGE_LIMIT;
                case DOCUMENT -> DOCUMENT_LIMIT;
                case TEXT -> TEXT_LIMIT;
            };
            data = stream.readNBytes(limit + 1);
            if (data.length == 0 || data.length > limit) throw invalid("file_bytes");
            switch (format.kind()) {
                case IMAGE -> {
                    preview = image(data, format.mime(), false);
                    if (!ChatFileContent.acceptsMime(format, type)) LOG.info("chat_image_mime_corrected format={}", format);
                }
                case DOCUMENT -> ChatFileContent.validateDocument(format, data);
                case TEXT -> {
                    var text = StandardCharsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(data));
                    if (text.toString().indexOf(0) >= 0) throw invalid();
                }
            }
        } catch (IOException e) {
            throw invalid();
        }
        String id = ChatIdentity.id();
        var file = new Stored(id, owner, null, catalog.storage().prefix() + "/uploads/" + ChatIdentity.id(),
                name, format.mime(), data.length, "STAGING", null);
        mapper.stage(file);
        objects.write(file, data, preview);
        if (mapper.publish(id) != 1) throw new ChatFailure(ChatError.DEPENDENCY_UNAVAILABLE);
        return file.info();
    }

    private static ChatFailure invalid() { return new ChatFailure(ChatError.UNSUPPORTED_FILE); }

    private static ChatFailure invalid(String reason) {
        LOG.warn("chat_file_rejected reason={}", reason);
        return invalid();
    }

    String stageGenerated(String owner, byte[] data, Runnable checkActive) {
        if (data.length == 0 || data.length > IMAGE_LIMIT) throw invalid();
        // Select a decoder from the two allowed formats. The decoder verifies actual content.
        boolean png = data[0] == (byte) 0x89;
        String mime = png ? "image/png" : "image/jpeg";
        byte[] preview = image(data, mime, false, true);
        checkActive.run();
        String id = ChatIdentity.id();
        var file = new Stored(id, owner, null, catalog.storage().prefix() + "/generated/" + id,
                id + (png ? ".png" : ".jpg"), mime, data.length, "STAGING", null);
        mapper.stage(file);
        objects.write(file, data, preview);
        return id;
    }

    // Bound decoded memory through source subsampling. Re-encode model input without EXIF.
    byte[] image(byte[] data, String mime, boolean forModel) {
        return image(data, mime, forModel, forModel);
    }

    private byte[] image(byte[] data, String mime, boolean forModel, boolean accepted) {
        // Do not queue uploads ahead of accepted runs. A zero timeout still honors fairness.
        try {
            if (!decoders.tryAcquire(accepted ? MODEL_DECODE_WAIT_SECONDS : 0, TimeUnit.SECONDS)) {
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
                if (forModel && ImageIO.write(decoded, format, out) && out.size() <= IMAGE_LIMIT) {
                    return out.toByteArray();
                }
                out.reset();
                int type = format.equals("jpeg") ? BufferedImage.TYPE_INT_RGB : BufferedImage.TYPE_INT_ARGB;
                var resized = scaled(decoded, forModel ? FALLBACK_EDGE : PREVIEW_EDGE, type);
                if (!ImageIO.write(resized, format, out) || out.size() > IMAGE_LIMIT) throw invalid();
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

    public PrivateObjects.Access access(String owner, String id, String purpose) {
        Stored file = mapper.available(id, owner);
        if (catalog.storage() == null || file == null) throw new ChatFailure(ChatError.NOT_FOUND);
        return objects.access(file, purpose);
    }

    List<Stored> resolve(String owner, String session, List<String> ids, ChatModels.Choice choice, boolean bind) {
        int total = 0;
        List<Stored> result = new ArrayList<>();
        for (String id : ids) {
            Stored file = mapper.available(id, owner);
            if (file == null || file.sessionId() != null && !session.equals(file.sessionId())
                    || file.sessionId() == null && (!bind || mapper.bind(id, owner, session) != 1)) {
                throw new ChatFailure(ChatError.ATTACHMENT_UNAVAILABLE);
            }
            total += file.byteSize();
            if (total > 10 * MIB || !choice.fileTypes().supports(ChatFileType.of(file.fileName()))) throw invalid();
            result.add(file);
        }
        return result;
    }

    byte[] read(Stored file) {
        byte[] data = objects.read(file);
        return file.mimeType().startsWith("image/") ? image(data, file.mimeType(), true) : data;
    }

    @PostConstruct
    void start() {
        if (catalog.storage() != null) cleaner.scheduleWithFixedDelay(this::cleanup, 1, 1, TimeUnit.MINUTES);
    }

    void cleanup() {
        List<Stored> expired;
        try {
            expired = mapper.expired();
        } catch (RuntimeException ex) {
            // An uncaught failure would permanently suppress the scheduled cleanup.
            LOG.warn("chat_file_cleanup_deferred error={}", ex.getClass().getSimpleName());
            return;
        }
        for (Stored file : expired) {
            try {
                if (mapper.markDeleting(file.id()) != 1) continue;
                objects.delete(file);
                mapper.removed(file.id());
            } catch (RuntimeException ex) {
                // A failed object is retried after its deletion lease. Keep processing the rest of the batch.
                LOG.warn("chat_file_cleanup_deferred error={}", ex.getClass().getSimpleName());
            }
        }
    }

    @PreDestroy
    void close() { cleaner.shutdownNow(); }
}
