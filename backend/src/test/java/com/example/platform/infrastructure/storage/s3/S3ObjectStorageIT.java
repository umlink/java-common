package com.example.platform.infrastructure.storage.s3;

import com.example.platform.IsolatedTestContextLoader;
import com.example.platform.infrastructure.storage.ObjectStorage;
import java.io.ByteArrayInputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.NoSuchFileException;
import java.time.Duration;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import software.amazon.awssdk.services.s3.S3Client;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** Run explicitly against a disposable, loopback-only S3 server with test credentials. */
class S3ObjectStorageIT {
    @Test
    void privateObjectRoundTrip() {
        String bucket = "test-" + UUID.randomUUID();
        new ApplicationContextRunner()
                .withInitializer(context -> IsolatedTestContextLoader.isolate(context.getEnvironment()))
                .withConfiguration(AutoConfigurations.of(S3StorageConfiguration.class))
                .withPropertyValues("platform.storage.enabled=true",
                        "platform.storage.endpoint=http://127.0.0.1:49186",
                        "platform.storage.bucket=" + bucket, "platform.storage.prefix=files",
                        "platform.storage.region=us-east-1", "platform.storage.access-key-id=fixture",
                        "platform.storage.secret-access-key=fixture-secret")
                .run(app -> {
                    var client = app.getBean(S3Client.class);
                    var storage = app.getBean(ObjectStorage.class);
                    String key = "reports/数据 1.txt";
                    client.createBucket(request -> request.bucket(bucket));
                    try {
                        byte[] content = "hello 世界".getBytes(UTF_8);
                        storage.put(key, new ByteArrayInputStream(content), content.length, "text/plain");
                        try (var body = storage.get(key)) {
                            assertThat(body.readAllBytes()).isEqualTo(content);
                        }
                        checkDownload(storage.presignGet(key, Duration.ofMinutes(1)), content);
                        storage.delete(key);
                        assertThatThrownBy(() -> storage.get(key)).isInstanceOf(NoSuchFileException.class);
                    } finally {
                        storage.delete(key);
                        client.deleteBucket(request -> request.bucket(bucket));
                    }
                });
    }

    private static void checkDownload(URI signed, byte[] content) throws Exception {
        try (var http = HttpClient.newHttpClient()) {
            URI unsigned = new URI(signed.getScheme(), signed.getAuthority(), signed.getPath(), null, null);
            assertThat(download(http, unsigned).statusCode()).isEqualTo(403);
            var response = download(http, signed);
            assertThat(response.statusCode()).isEqualTo(200);
            assertThat(response.headers().firstValue("cache-control")).contains("private, no-store");
            assertThat(response.body()).isEqualTo(content);
        }
    }

    private static HttpResponse<byte[]> download(HttpClient client, URI url) throws Exception {
        var request = HttpRequest.newBuilder(url).timeout(Duration.ofSeconds(5)).build();
        return client.send(request, HttpResponse.BodyHandlers.ofByteArray());
    }
}
