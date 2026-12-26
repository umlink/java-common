package com.example.platform.infrastructure;

import co.elastic.clients.elasticsearch.ElasticsearchClient;
import com.example.platform.IsolatedTestContextLoader;
import com.example.platform.infrastructure.storage.ObjectStorage;
import com.zaxxer.hikari.HikariDataSource;
import java.io.IOException;
import java.net.URL;
import java.net.URLClassLoader;
import javax.sql.DataSource;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.boot.context.annotation.ImportCandidates;
import org.springframework.boot.data.elasticsearch.autoconfigure.DataElasticsearchAutoConfiguration;
import org.springframework.boot.data.redis.autoconfigure.DataRedisAutoConfiguration;
import org.springframework.boot.elasticsearch.autoconfigure.ElasticsearchClientAutoConfiguration;
import org.springframework.boot.flyway.autoconfigure.FlywayAutoConfiguration;
import org.springframework.boot.jdbc.autoconfigure.DataSourceAutoConfiguration;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.mock.env.MockEnvironment;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

class InfrastructureProfilesTest {
    // Exercise each client with only the supplied properties, without application or deployment YAML.
    private final ApplicationContextRunner runner = new ApplicationContextRunner()
            .withInitializer(context -> IsolatedTestContextLoader.isolate(context.getEnvironment()))
            .withUserConfiguration(TestApplication.class);

    @TestConfiguration(proxyBeanMethods = false)
    @EnableAutoConfiguration
    static class TestApplication {}

    @ParameterizedTest
    @ValueSource(classes = {DataSourceAutoConfiguration.class, FlywayAutoConfiguration.class,
            DataRedisAutoConfiguration.class, ElasticsearchClientAutoConfiguration.class,
            DataElasticsearchAutoConfiguration.class})
    void disabledProfilesExcludeEveryImportInEachBootModule(Class<?> marker) throws IOException {
        // Read only this module's declarations so a package move cannot silently bypass the filter.
        URL module = marker.getProtectionDomain().getCodeSource().getLocation();
        try (var loader = new URLClassLoader(new URL[]{module}, null)) {
            var imports = ImportCandidates.load(AutoConfiguration.class, loader).getCandidates();
            assertThat(imports).contains(marker.getName());
            var filter = new InfrastructureImportFilter();
            filter.setEnvironment(new MockEnvironment());
            assertThat(filter.match(imports.toArray(String[]::new), null)).as("Imports: %s", imports).containsOnly(false);
        }
    }

    @Test
    void endpointsAloneDoNotActivateClients() {
        runner.withPropertyValues("spring.datasource.url=jdbc:mysql://localhost:1/test",
                "spring.data.redis.host=localhost", "spring.elasticsearch.uris=http://localhost:1").run(context -> {
                    assertThat(context).hasNotFailed().doesNotHaveBean(DataSource.class)
                            .doesNotHaveBean(StringRedisTemplate.class).doesNotHaveBean(ElasticsearchClient.class);
                });
    }

    @ParameterizedTest
    @CsvSource({"redis,spring.data.redis.host", "elasticsearch,spring.elasticsearch.uris",
            "mysql,spring.datasource.url"})
    void enabledFeatureRequiresItsEndpoint(String profile, String key) {
        runner.withPropertyValues("spring.profiles.active=" + profile).run(context ->
                assertThat(context.getStartupFailure()).hasStackTraceContaining("Configure an explicit endpoint:")
                        .hasStackTraceContaining(key));
    }

    @Test
    void persistencePoolDefaultsFitTheContainerReadinessTimeout() {
        new ApplicationContextRunner().withInitializer(IsolatedTestContextLoader::loadConfig)
                .withUserConfiguration(TestApplication.class)
                .withPropertyValues("spring.profiles.active=persistence", "spring.flyway.enabled=false",
                        "spring.datasource.url=jdbc:mysql://localhost:1/test")
                .run(context -> {
                    var pool = context.getBean(HikariDataSource.class);
                    assertThat(pool.getConnectionTimeout()).isEqualTo(2000);
                    assertThat(pool.getValidationTimeout()).isEqualTo(1000);
                });
    }

    @Test
    void missingRedisDriverFailsBeforeServingTraffic() {
        runner.withPropertyValues("spring.profiles.active=redis", "spring.data.redis.host=localhost",
                "spring.data.redis.client-type=jedis").run(context ->
                assertThat(context.getStartupFailure()).hasStackTraceContaining("RedisConnectionFactory"));
    }

    @Test
    void enabledStorageRequiresAnImplementationAndAcceptsAReplacement() {
        runner.withPropertyValues("platform.storage.enabled=1").run(context ->
                assertThat(context.getStartupFailure()).hasStackTraceContaining("ObjectStorage"));
        var replacement = mock(ObjectStorage.class);
        runner.withPropertyValues("platform.storage.enabled=true")
                .withBean(ObjectStorage.class, () -> replacement)
                .run(context -> assertThat(context.getBean(ObjectStorage.class)).isSameAs(replacement));
    }

    @ParameterizedTest
    @CsvSource({"redis,spring.data.redis.host=localhost", "elasticsearch,spring.elasticsearch.uris=http://localhost:9200"})
    void eachClientCanBeEnabledIndependently(String profile, String setting) {
        runner.withPropertyValues("spring.profiles.active=" + profile, setting).run(context -> {
            assertThat(context).hasNotFailed().doesNotHaveBean(DataSource.class);
            assertThat(context.getBeansOfType(StringRedisTemplate.class)).hasSize(profile.equals("redis") ? 1 : 0);
            assertThat(context.getBeansOfType(ElasticsearchClient.class)).hasSize(profile.equals("elasticsearch") ? 1 : 0);
        });
    }
}
