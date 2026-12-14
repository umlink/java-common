package com.example.platform.infrastructure.storage.s3;

import com.example.platform.infrastructure.storage.ObjectStorage;
import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.nio.file.NoSuchFileException;
import java.time.Duration;
import software.amazon.awssdk.core.exception.SdkException;
import software.amazon.awssdk.core.sync.RequestBody;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.model.NoSuchKeyException;
import software.amazon.awssdk.services.s3.presigner.S3Presigner;

final class S3ObjectStorage implements ObjectStorage {
    private final String bucket;
    private final String prefix;
    private final S3Client client;
    private final S3Presigner signer;

    S3ObjectStorage(String bucket, String prefix, S3Client client, S3Presigner signer) {
        this.bucket = bucket;
        this.prefix = prefix;
        this.client = client;
        this.signer = signer;
    }

    private String objectKey(String key) {
        // Keep signed paths stable when a browser or reverse proxy normalizes URL segments.
        if (key.isBlank() || key.contains("\\") || key.codePoints().anyMatch(Character::isISOControl)) {
            throw new IllegalArgumentException("Invalid object key");
        }
        for (String segment : key.split("/", -1)) {
            if (segment.isEmpty() || segment.equals(".") || segment.equals("..")) {
                throw new IllegalArgumentException("Expected a relative object key");
            }
        }
        return prefix + "/" + key;
    }

    @Override
    public void put(String key, InputStream content, long length, String contentType) throws IOException {
        try {
            client.putObject(r -> r.bucket(bucket).key(objectKey(key)).contentType(contentType)
                    .cacheControl("private, no-store"), RequestBody.fromInputStream(content, length));
        } catch (SdkException ex) {
            throw new IOException("Object upload failed", ex);
        }
    }

    @Override
    public InputStream get(String key) throws IOException {
        try {
            return client.getObject(r -> r.bucket(bucket).key(objectKey(key)));
        } catch (NoSuchKeyException ex) {
            throw new NoSuchFileException(key);
        } catch (SdkException ex) {
            throw new IOException("Object read failed", ex);
        }
    }

    @Override
    public void delete(String key) throws IOException {
        try {
            client.deleteObject(r -> r.bucket(bucket).key(objectKey(key)));
        } catch (SdkException ex) {
            throw new IOException("Object deletion failed", ex);
        }
    }

    @Override
    public URI presignGet(String key, Duration ttl) throws IOException {
        if (ttl.toSeconds() < 1 || ttl.toSeconds() > 300 || ttl.getNano() != 0) {
            throw new IllegalArgumentException("Expected a lifetime of 1 to 300 whole seconds");
        }
        try {
            return signer.presignGetObject(r -> r.signatureDuration(ttl)
                    .getObjectRequest(get -> get.bucket(bucket).key(objectKey(key)))).httpRequest().getUri();
        } catch (SdkException ex) {
            throw new IOException("Object signing failed", ex);
        }
    }
}
