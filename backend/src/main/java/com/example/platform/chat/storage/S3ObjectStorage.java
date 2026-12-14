package com.example.platform.chat.storage;

import com.example.platform.chat.config.ChatCatalog;
import com.example.platform.chat.config.ChatSettings;
import com.example.platform.chat.domain.ChatError;
import com.example.platform.chat.domain.ChatFailure;
import com.example.platform.chat.domain.ChatInputs.Access;
import com.example.platform.chat.domain.ChatInputs.Stored;
import jakarta.annotation.PreDestroy;
import java.io.IOException;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;
import software.amazon.awssdk.auth.credentials.AwsBasicCredentials;
import software.amazon.awssdk.auth.credentials.StaticCredentialsProvider;
import software.amazon.awssdk.core.exception.SdkException;
import software.amazon.awssdk.core.sync.RequestBody;
import software.amazon.awssdk.http.apache5.Apache5HttpClient;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.S3Configuration;
import software.amazon.awssdk.services.s3.model.GetObjectRequest;
import software.amazon.awssdk.services.s3.presigner.S3Presigner;

@Component
@Profile(ChatSettings.PROFILE)
@ConditionalOnProperty("chat.catalog.storage.bucket")
@EnableConfigurationProperties(S3Settings.class)
public class S3ObjectStorage implements ObjectStorage {
    private static final String CACHE_CONTROL = "private, no-store";
    private final S3Settings config;
    private final S3Client store;
    private final S3Presigner signer;

    public S3ObjectStorage(S3Settings config, ChatCatalog catalog) {
        this.config = config;
        if (catalog.storage() == null) throw new IllegalArgumentException("Missing chat.catalog.storage.prefix");
        Duration timeout = catalog.storage().timeout();
        var credentials = StaticCredentialsProvider.create(AwsBasicCredentials.create(
                config.accessKeyId(), config.accessKeySecret()));
        var region = Region.of(config.region());
        var s3 = S3Configuration.builder().pathStyleAccessEnabled(true).build();
        store = S3Client.builder().credentialsProvider(credentials).region(region).serviceConfiguration(s3)
                .endpointOverride(config.endpoint())
                .httpClientBuilder(Apache5HttpClient.builder().maxConnections(16)
                        .connectionTimeout(Duration.ofSeconds(3)).connectionAcquisitionTimeout(Duration.ofSeconds(3))
                        .socketTimeout(timeout))
                .overrideConfiguration(c -> c.apiCallTimeout(timeout).retryStrategy(retry -> retry.maxAttempts(1)))
                .build();
        // Sign the browser-visible origin directly. Changing the host after signing invalidates SigV4.
        signer = S3Presigner.builder().credentialsProvider(credentials).region(region).serviceConfiguration(s3)
                .endpointOverride(config.domain()).build();
    }

    @PreDestroy
    public void close() {
        try {
            signer.close();
        } finally {
            store.close();
        }
    }

    @Override
    public void write(Stored file, byte[] data, byte[] preview) {
        try {
            put(file.objectKey(), file.mimeType(), data);
            if (preview != null) put(previewKey(file), "image/png", preview);
        } catch (SdkException e) {
            throw new ChatFailure(ChatError.DEPENDENCY_UNAVAILABLE);
        }
    }

    private void put(String key, String mime, byte[] data) {
        store.putObject(r -> r.bucket(config.bucket()).key(key).contentType(mime)
                .cacheControl(CACHE_CONTROL), RequestBody.fromBytes(data));
    }

    @Override
    public byte[] read(Stored file) {
        try (var input = store.getObject(r -> r.bucket(config.bucket()).key(file.objectKey()))) {
            Long length = input.response().contentLength();
            if (length == null || length != file.byteSize()) {
                input.abort();
                throw new ChatFailure(ChatError.ATTACHMENT_UNAVAILABLE);
            }
            byte[] bytes = input.readNBytes(file.byteSize() + 1);
            if (bytes.length != file.byteSize()) throw new ChatFailure(ChatError.ATTACHMENT_UNAVAILABLE);
            return bytes;
        } catch (IOException | SdkException e) {
            throw new ChatFailure(ChatError.ATTACHMENT_UNAVAILABLE);
        }
    }

    @Override
    public void delete(Stored file) {
        if (file.mimeType().startsWith("image/")) {
            store.deleteObject(r -> r.bucket(config.bucket()).key(previewKey(file)));
        }
        store.deleteObject(r -> r.bucket(config.bucket()).key(file.objectKey()));
    }

    private static String previewKey(Stored file) {
        return file.objectKey() + ".preview.png";
    }

    @Override
    public Access access(Stored file, String purpose) {
        Instant now = Instant.now();
        long seconds = MAX_LINK_TTL.toSeconds();
        if (file.expiresAt() != null) {
            long remaining = Duration.between(now, file.expiresAt().toInstant(ZoneOffset.UTC)).toSeconds();
            // SigV4 signs in whole seconds. Leave room for rounding when a draft is about to expire.
            seconds = Math.min(seconds, remaining - 1);
        }
        if (seconds < 1) throw new ChatFailure(ChatError.NOT_FOUND);
        Duration ttl = Duration.ofSeconds(seconds);
        var request = GetObjectRequest.builder().bucket(config.bucket()).key(file.objectKey())
                .responseCacheControl(CACHE_CONTROL);
        if ("download".equals(purpose)) {
            String name = URLEncoder.encode(file.fileName(), StandardCharsets.UTF_8).replace("+", "%20").replace("*", "%2A");
            request.responseContentDisposition("attachment; filename*=UTF-8''" + name);
        } else if (file.mimeType().startsWith("image/") && "preview".equals(purpose)) {
            request.key(previewKey(file));
        } else if (!"original".equals(purpose) || !file.mimeType().startsWith("image/")) {
            throw new ChatFailure(ChatError.INVALID_INPUT);
        }
        var signed = signer.presignGetObject(r -> r.signatureDuration(ttl).getObjectRequest(request.build()));
        return new Access(signed.url().toString(), signed.expiration());
    }
}
