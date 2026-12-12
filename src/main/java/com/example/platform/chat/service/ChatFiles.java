package com.example.platform.chat.service;

import com.example.platform.chat.config.ChatCatalog;
import com.example.platform.chat.domain.ChatError;
import com.example.platform.chat.domain.ChatFailure;
import com.example.platform.chat.domain.ChatIdentity;
import com.example.platform.chat.domain.ChatInputs.FileInfo;
import com.example.platform.chat.domain.ChatInputs.Stored;
import com.example.platform.chat.mapper.ChatInputMapper;
import jakarta.annotation.PostConstruct;
import jakarta.annotation.PreDestroy;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.Executors;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import javax.imageio.ImageIO;
import javax.imageio.stream.MemoryCacheImageInputStream;
import org.slf4j.LoggerFactory;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Service;

@Service
@Profile("chat")
public class ChatFiles {
    private static final int MIB = 1024 * 1024;
    static final int IMAGE_LIMIT = 5 * MIB;
    // Even an uncompressible 8-bit RGBA image at this size leaves room for PNG framing.
    private static final int FALLBACK_EDGE = 1024;
    private static final int PREVIEW_EDGE = 640;
    private static final int MODEL_DECODE_WAIT_SECONDS = 2;
    private final Semaphore decoders = new Semaphore(2, true);
    private final ChatInputMapper mapper;
    private final ChatCatalog catalog;
    private final ChatModels models;
    private final PrivateObjects objects;
    private final ChatRedis redis;
    private final java.util.concurrent.ScheduledExecutorService cleaner =
            Executors.newSingleThreadScheduledExecutor(Thread.ofPlatform().daemon().name("chat-files").factory());

    public ChatFiles(ChatInputMapper mapper, ChatCatalog catalog, PrivateObjects objects, ChatRedis redis, ChatModels models) {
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
        String mime = switch (name.substring(name.lastIndexOf('.') + 1).toLowerCase(Locale.ROOT)) {
            case "png" -> "image/png";
            case "jpg", "jpeg" -> "image/jpeg";
            case "txt" -> "text/plain";
            case "md", "markdown" -> "text/markdown";
            default -> throw invalid();
        };
        if (!name.contains(".") || type != null && !type.equals(mime) && !type.equals("application/octet-stream")
                && !(mime.equals("text/markdown") && type.equals("text/plain"))) throw invalid();
        boolean image = mime.startsWith("image/");
        if (models.list(false).stream().noneMatch(m -> image ? m.supportsMultimodal() : m.textFiles())) throw invalid();
        byte[] data;
        byte[] preview = null;
        try {
            int limit = image ? IMAGE_LIMIT : 65536;
            data = stream.readNBytes(limit + 1);
            if (data.length == 0 || data.length > limit) throw invalid();
            if (image) preview = image(data, mime, false);
            else if (StandardCharsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(data)).toString().indexOf(0) >= 0) {
                throw invalid();
            }
        } catch (IOException e) {
            throw invalid();
        }
        String id = ChatIdentity.id();
        var file = new Stored(id, owner, null, catalog.storage().prefix() + "/uploads/" + ChatIdentity.id(),
                name, mime, data.length, "STAGING", null);
        mapper.stage(file);
        objects.write(file, data, preview);
        if (mapper.publish(id) != 1) throw new ChatFailure(ChatError.DEPENDENCY_UNAVAILABLE);
        return file.info();
    }

    private static ChatFailure invalid() { return new ChatFailure(ChatError.UNSUPPORTED_FILE); }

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

    // Decode only after checking the declared dimensions. Re-encode model input without EXIF.
    byte[] image(byte[] data, String mime, boolean forModel) {
        return image(data, mime, forModel, forModel);
    }

    private byte[] image(byte[] data, String mime, boolean forModel, boolean accepted) {
        // Do not queue uploads ahead of accepted runs. A zero timeout still honors fairness.
        try {
            if (!decoders.tryAcquire(accepted ? MODEL_DECODE_WAIT_SECONDS : 0, TimeUnit.SECONDS)) {
                throw new ChatFailure(ChatError.TOO_MANY_REQUESTS);
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new ChatFailure(ChatError.DEPENDENCY_UNAVAILABLE);
        }
        try (var stream = new MemoryCacheImageInputStream(new ByteArrayInputStream(data))) {
            var reader = ImageIO.getImageReadersByMIMEType(mime).next();
            try {
                reader.setInput(stream, true, true);
                if ((long) reader.getWidth(0) * reader.getHeight(0) > 16_000_000) throw invalid();
                BufferedImage decoded = reader.read(0);
                var out = new ByteArrayOutputStream();
                String format = forModel ? mime.substring(6) : "png";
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
            throw invalid();
        } finally {
            decoders.release();
        }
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
            if (total > 10 * MIB || !(file.mimeType().startsWith("image/")
                    ? choice.supportsMultimodal() : choice.textFiles())) throw invalid();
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
        try {
            for (Stored file : mapper.expired()) {
                if (mapper.markDeleting(file.id()) != 1) continue;
                objects.delete(file);
                mapper.removed(file.id());
            }
        } catch (RuntimeException ex) {
            LoggerFactory.getLogger(ChatFiles.class).warn("chat_file_cleanup_deferred error={}", ex.getClass().getSimpleName());
        }
    }

    @PreDestroy
    void close() { cleaner.shutdownNow(); }
}
