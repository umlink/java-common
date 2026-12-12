package com.example.platform.chat.service;

import com.aliyun.oss.ClientBuilderConfiguration;
import com.aliyun.oss.OSS;
import com.aliyun.oss.OSSClientBuilder;
import com.aliyun.oss.common.auth.DefaultCredentialProvider;
import com.aliyun.oss.common.comm.SignVersion;
import com.aliyun.oss.model.GeneratePresignedUrlRequest;
import com.aliyun.oss.model.ObjectMetadata;
import com.aliyun.oss.model.ResponseHeaderOverrides;
import com.example.platform.chat.config.ChatCatalog;
import com.example.platform.chat.domain.ChatError;
import com.example.platform.chat.domain.ChatFailure;
import com.example.platform.chat.domain.ChatInputs.Stored;
import jakarta.annotation.PreDestroy;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Date;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;

@Component
@Profile("chat")
public class PrivateObjects {
    private final ChatCatalog.Storage config;
    private final OSS store;
    private final OSS signer;

    public PrivateObjects(ChatCatalog catalog) {
        config = catalog.storage();
        store = config == null ? null : client(config.endpoint(), false);
        signer = config == null ? null : client(config.domain(), true);
    }

    private OSS client(String endpoint, boolean cname) {
        var options = new ClientBuilderConfiguration();
        options.setSignatureVersion(SignVersion.V4);
        options.setSupportCname(cname);
        options.setConnectionTimeout(3000);
        options.setConnectionRequestTimeout(3000);
        options.setSocketTimeout(10000);
        options.setMaxErrorRetry(0);
        return OSSClientBuilder.create().endpoint(endpoint).region(config.region()).clientConfiguration(options)
                .credentialsProvider(new DefaultCredentialProvider(config.accessKeyId(), config.accessKeySecret())).build();
    }

    @PreDestroy
    void close() {
        if (store != null) store.shutdown();
        if (signer != null) signer.shutdown();
    }

    void write(Stored file, byte[] data) {
        var meta = new ObjectMetadata();
        meta.setContentType(file.mimeType());
        meta.setContentLength(data.length);
        meta.setCacheControl("private, no-store");
        try {
            store.putObject(config.bucket(), file.objectKey(), new ByteArrayInputStream(data), meta);
        } catch (RuntimeException e) {
            throw new ChatFailure(ChatError.DEPENDENCY_UNAVAILABLE);
        }
    }

    byte[] read(Stored file) {
        try (var object = store.getObject(config.bucket(), file.objectKey())) {
            byte[] bytes = object.getObjectContent().readNBytes(file.byteSize() + 1);
            if (bytes.length != file.byteSize()) throw new IOException("Size changed");
            return bytes;
        } catch (IOException | RuntimeException ex) {
            throw new ChatFailure(ChatError.ATTACHMENT_UNAVAILABLE);
        }
    }

    void delete(String key) {
        store.deleteObject(config.bucket(), key);
    }

    public record Access(String url, Instant expiresAt) {}

    Access access(Stored file, String purpose) {
        Instant expiry = Instant.now().plusSeconds(300);
        if (file.expiresAt() != null && file.expiresAt().toInstant(ZoneOffset.UTC).isBefore(expiry)) {
            expiry = file.expiresAt().toInstant(ZoneOffset.UTC);
        }
        var request = new GeneratePresignedUrlRequest(config.bucket(), file.objectKey());
        request.setExpiration(Date.from(expiry));
        var headers = new ResponseHeaderOverrides();
        headers.setCacheControl("private, no-store");
        if ("download".equals(purpose)) {
            String name = URLEncoder.encode(file.fileName(), StandardCharsets.UTF_8).replace("+", "%20");
            headers.setContentDisposition("attachment; filename*=UTF-8''" + name);
        } else if (file.mimeType().startsWith("image/") && "preview".equals(purpose)) {
            request.setProcess("image/resize,w_640");
        } else if (!"original".equals(purpose) || !file.mimeType().startsWith("image/")) {
            throw new ChatFailure(ChatError.INVALID_INPUT);
        }
        request.setResponseHeaders(headers);
        return new Access(signer.generatePresignedUrl(request).toString(), expiry);
    }
}
