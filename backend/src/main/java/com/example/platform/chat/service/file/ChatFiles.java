package com.example.platform.chat.service.file;

import com.example.platform.chat.config.ChatCatalog;
import com.example.platform.chat.config.ChatSettings;
import com.example.platform.chat.domain.ChatError;
import com.example.platform.chat.domain.ChatFailure;
import com.example.platform.chat.domain.ChatFileType;
import com.example.platform.chat.domain.ChatIdentity;
import com.example.platform.chat.domain.ChatInputs;
import com.example.platform.chat.domain.ChatInputs.FileInfo;
import com.example.platform.chat.domain.ChatInputs.Stored;
import com.example.platform.chat.mapper.ChatInputMapper;
import com.example.platform.chat.redis.RedisChatQuota;
import com.example.platform.chat.service.file.ChatImageProcessor.Purpose;
import com.example.platform.chat.service.model.ChatModels;
import com.example.platform.chat.storage.ObjectStorage;
import jakarta.annotation.PostConstruct;
import jakarta.annotation.PreDestroy;
import java.io.IOException;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Executors;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Service;

@Service
@Profile("chat")
public class ChatFiles {
    private static final Logger LOG = LoggerFactory.getLogger(ChatFiles.class);
    private static final int MIB = 1024 * 1024;
    private static final int DOCUMENT_LIMIT = 5 * MIB;
    private static final int TEXT_LIMIT = 64 * 1024;
    private final ChatImageProcessor images;
    private final Semaphore uploads;
    private final ChatInputMapper mapper;
    private final ChatCatalog catalog;
    private final ChatModels models;
    private final @Nullable ObjectStorage objects;
    private final RedisChatQuota quota;
    private final java.util.concurrent.ScheduledExecutorService cleaner =
            Executors.newSingleThreadScheduledExecutor(Thread.ofPlatform().daemon().name("chat-files").factory());

    public ChatFiles(ChatInputMapper mapper, ChatCatalog catalog, @Nullable ObjectStorage objects, RedisChatQuota quota,
                     ChatModels models, ChatSettings settings) {
        images = new ChatImageProcessor(settings.imageDecoders());
        uploads = new Semaphore(settings.uploadSlots());
        this.models = models;
        this.mapper = mapper;
        this.catalog = catalog;
        this.objects = objects;
        this.quota = quota;
    }

    public FileInfo upload(String owner, String name, String type, InputStream stream) {
        if (objects == null) throw new ChatFailure(ChatError.UNSUPPORTED_FILE);
        quota.limitUploads(owner);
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
                case IMAGE -> ChatInputs.IMAGE_LIMIT;
                case DOCUMENT -> DOCUMENT_LIMIT;
                case TEXT -> TEXT_LIMIT;
            };
            data = stream.readNBytes(limit + 1);
            if (data.length == 0 || data.length > limit) throw invalid("file_bytes");
            switch (format.kind()) {
                case IMAGE -> {
                    preview = images.process(data, format.mime(), Purpose.UPLOAD_PREVIEW);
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

    public String stageGenerated(String owner, byte[] data, Runnable checkActive) {
        if (data.length == 0 || data.length > ChatInputs.IMAGE_LIMIT) throw invalid();
        // Select a decoder from the two allowed formats. The decoder verifies actual content.
        boolean png = data[0] == (byte) 0x89;
        String mime = png ? "image/png" : "image/jpeg";
        byte[] preview = images.process(data, mime, Purpose.GENERATED_PREVIEW);
        checkActive.run();
        String id = ChatIdentity.id();
        var file = new Stored(id, owner, null, catalog.storage().prefix() + "/generated/" + id,
                id + (png ? ".png" : ".jpg"), mime, data.length, "STAGING", null);
        mapper.stage(file);
        objects.write(file, data, preview);
        return id;
    }

    public ChatInputs.Access access(String owner, String id, String purpose) {
        Stored file = mapper.available(id, owner);
        if (objects == null || file == null) throw new ChatFailure(ChatError.NOT_FOUND);
        return objects.access(file, purpose);
    }

    public List<Stored> resolve(String owner, String session, List<String> ids, ChatModels.Choice choice, boolean bind) {
        int total = 0;
        List<Stored> result = new ArrayList<>();
        for (String id : ids) {
            Stored file = mapper.available(id, owner);
            if (file == null || file.sessionId() != null && !session.equals(file.sessionId())) {
                throw new ChatFailure(ChatError.ATTACHMENT_UNAVAILABLE);
            }
            if (file.sessionId() == null) {
                if (!bind) throw new ChatFailure(ChatError.ATTACHMENT_UNAVAILABLE);
                int bound = mapper.bind(id, owner, session);
                if (bound != 1) throw new ChatFailure(ChatError.ATTACHMENT_UNAVAILABLE);
            }
            total += file.byteSize();
            if (total > 10 * MIB || !choice.fileTypes().supports(ChatFileType.of(file.fileName()))) throw invalid();
            result.add(file);
        }
        return result;
    }

    public byte[] read(Stored file) {
        if (objects == null) throw new ChatFailure(ChatError.ATTACHMENT_UNAVAILABLE);
        byte[] data = objects.read(file);
        return file.mimeType().startsWith("image/") ? images.process(data, file.mimeType(), Purpose.MODEL_INPUT) : data;
    }

    @PostConstruct
    void start() {
        if (catalog.storage() == null && objects == null) return;
        if (catalog.storage() == null || objects == null) {
            throw new IllegalStateException("Chat storage requires a prefix and one ObjectStorage implementation");
        }
        cleaner.scheduleWithFixedDelay(this::cleanup, 1, 1, TimeUnit.MINUTES);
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
