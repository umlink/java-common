package com.example.platform.infrastructure.storage.s3;

import com.example.platform.infrastructure.storage.ObjectStorage;
import java.time.Duration;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import software.amazon.awssdk.auth.credentials.AwsBasicCredentials;
import software.amazon.awssdk.auth.credentials.StaticCredentialsProvider;
import software.amazon.awssdk.http.apache5.Apache5HttpClient;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.S3Configuration;
import software.amazon.awssdk.services.s3.presigner.S3Presigner;

@AutoConfiguration
@ConditionalOnProperty(prefix = "platform.storage", name = "enabled", havingValue = "true")
@ConditionalOnMissingBean(ObjectStorage.class)
@EnableConfigurationProperties(S3Properties.class)
public class S3StorageConfiguration {
    @Bean
    S3Client storageClient(S3Properties settings) {
        var http = Apache5HttpClient.builder().connectionTimeout(Duration.ofSeconds(3))
                .connectionAcquisitionTimeout(Duration.ofSeconds(3)).socketTimeout(settings.timeout());
        return S3Client.builder().region(Region.of(settings.region())).credentialsProvider(credentials(settings))
                .endpointOverride(settings.endpoint()).forcePathStyle(true).httpClientBuilder(http)
                .overrideConfiguration(c -> c.apiCallTimeout(settings.timeout()).retryStrategy(r -> r.maxAttempts(1)))
                .build();
    }

    @Bean
    S3Presigner storageSigner(S3Properties settings) {
        // Sign the download origin itself. Rewriting a signed host would invalidate the signature.
        return S3Presigner.builder().region(Region.of(settings.region())).credentialsProvider(credentials(settings))
                .endpointOverride(settings.publicEndpoint())
                .serviceConfiguration(S3Configuration.builder().pathStyleAccessEnabled(true).build()).build();
    }

    @Bean
    ObjectStorage objectStorage(S3Properties settings, S3Client storageClient, S3Presigner storageSigner) {
        return new S3ObjectStorage(settings.bucket(), settings.prefix(), storageClient, storageSigner);
    }

    private static StaticCredentialsProvider credentials(S3Properties settings) {
        return StaticCredentialsProvider.create(AwsBasicCredentials.create(settings.accessKeyId(), settings.secretAccessKey()));
    }
}
