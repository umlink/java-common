package com.example.platform.infrastructure.storage.s3;

import com.example.platform.IsolatedTestContextLoader;
import com.example.platform.PlatformApplication;
import com.example.platform.infrastructure.storage.ObjectStorage;
import java.time.Duration;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.boot.test.context.runner.WebApplicationContextRunner;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.presigner.S3Presigner;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;
import static org.mockito.Mockito.mock;

class S3StorageConfigurationTest {
    private final WebApplicationContextRunner application = new WebApplicationContextRunner()
            .withInitializer(IsolatedTestContextLoader::loadConfig)
            .withUserConfiguration(PlatformApplication.class);
    private final ApplicationContextRunner context = new ApplicationContextRunner()
            .withInitializer(context -> IsolatedTestContextLoader.isolate(context.getEnvironment()))
            .withConfiguration(AutoConfigurations.of(S3StorageConfiguration.class));

    private static final String[] SETTINGS = {
            "platform.storage.enabled=true", "platform.storage.endpoint=https://internal.example.test",
            "platform.storage.region=us-east-1", "platform.storage.bucket=private-files",
            "platform.storage.prefix=reports", "platform.storage.access-key-id=fixture",
            "platform.storage.secret-access-key=fixture-secret"};
    private final ApplicationContextRunner enabled = context.withPropertyValues(SETTINGS);

    @Test
    void applicationDiscoversConfiguredStorage() {
        application.withPropertyValues(SETTINGS)
                .run(app -> assertThat(app).hasNotFailed().hasSingleBean(ObjectStorage.class));
    }

    @Test
    void applicationDoesNotCreateStorageClientsByDefault() {
        application.run(app -> assertThat(app).hasNotFailed().doesNotHaveBean(ObjectStorage.class)
                .doesNotHaveBean(S3Client.class).doesNotHaveBean(S3Presigner.class));
    }

    @Test
    void enablingStorageRequiresAnEndpoint() {
        application.withPropertyValues("platform.storage.enabled=true")
                .run(app -> assertThat(app.getStartupFailure()).hasStackTraceContaining("Storage requires HTTPS origins"));
    }

    @Test
    void disabledByDefault() {
        context.run(app -> assertThat(app).doesNotHaveBean(ObjectStorage.class)
                .doesNotHaveBean(S3Client.class).doesNotHaveBean(S3Presigner.class));
    }

    @Test
    void replacementDoesNotRequireS3Configuration() {
        var custom = mock(ObjectStorage.class);
        context.withPropertyValues("platform.storage.enabled=true")
                .withBean(ObjectStorage.class, () -> custom)
                .run(app -> {
                    assertThat(app).hasSingleBean(ObjectStorage.class).doesNotHaveBean(S3Client.class)
                            .doesNotHaveBean(S3Presigner.class).doesNotHaveBean(S3Properties.class);
                    assertThat(app.getBean(ObjectStorage.class)).isSameAs(custom);
                });
    }

    @ParameterizedTest
    @ValueSource(strings = {"endpoint=http://internal.example.test", "public-endpoint=https://user@files.example.test",
            "endpoint=https://files.example.test/path", "prefix=../other", "timeout=0s", "secret-access-key="})
    void invalidSettingsFailAtStartup(String setting) {
        enabled.withPropertyValues("platform.storage." + setting).run(app ->
                assertThat(app.getStartupFailure()).hasRootCauseInstanceOf(IllegalArgumentException.class));
    }

    @Test
    void signsThePublicOriginAndPrefixedPath() {
        enabled.withPropertyValues("platform.storage.public-endpoint=https://files.example.test").run(app -> {
            var storage = app.getBean(ObjectStorage.class);
            var url = storage.presignGet("daily/汇总 1.txt", Duration.ofMinutes(5));
            assertThat(url.getHost()).isEqualTo("files.example.test");
            assertThat(url.getPath()).isEqualTo("/private-files/reports/daily/汇总 1.txt");
            assertThat(url.getQuery()).contains("X-Amz-Expires=300", "X-Amz-Signature=");
            assertThat(app.getBean(S3Properties.class).toString()).doesNotContain("fixture");
        });
    }

    @Test
    void rejectsUnstablePathsAndInvalidLifetimes() {
        enabled.run(app -> {
            var storage = app.getBean(ObjectStorage.class);
            for (String key : new String[]{"/a", "a/", "a//b", "a/../b", "./b", "a\\b", "a\nb"}) {
                assertThatIllegalArgumentException().isThrownBy(() -> storage.presignGet(key, Duration.ofSeconds(1)));
            }
            for (Duration ttl : new Duration[]{Duration.ZERO, Duration.ofMillis(1500), Duration.ofSeconds(301)}) {
                assertThatIllegalArgumentException().isThrownBy(() -> storage.presignGet("a", ttl));
            }
        });
    }
}
