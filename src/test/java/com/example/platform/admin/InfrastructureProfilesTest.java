package com.example.platform.admin;

import co.elastic.clients.elasticsearch.ElasticsearchClient;
import com.baomidou.mybatisplus.extension.plugins.MybatisPlusInterceptor;
import com.example.platform.IsolatedTestContextLoader;
import com.example.platform.PlatformApplication;
import com.example.platform.agent.mapper.AgentMapper;
import com.example.platform.infrastructure.InfrastructureImportFilter;
import java.io.IOException;
import java.net.URL;
import java.net.URLClassLoader;
import javax.sql.DataSource;
import org.apache.ibatis.session.SqlSessionFactory;
import org.flywaydb.core.Flyway;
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
import org.springframework.boot.test.context.runner.WebApplicationContextRunner;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.mock.env.MockEnvironment;

import static org.assertj.core.api.Assertions.assertThat;

class InfrastructureProfilesTest {
    private static final String AGENT_MAPPER = AgentMapper.class.getName();
    // Exercise each client with only the supplied properties, without application or deployment YAML.
    private final ApplicationContextRunner runner = new ApplicationContextRunner()
            .withInitializer(context -> IsolatedTestContextLoader.isolate(context.getEnvironment()))
            .withUserConfiguration(TestApplication.class);
    private final WebApplicationContextRunner admin = new WebApplicationContextRunner()
            .withInitializer(IsolatedTestContextLoader::loadConfig)
            .withUserConfiguration(PlatformApplication.class);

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
    void defaultAdminDoesNotAssemblePersistence() {
        admin.run(context -> assertThat(context).hasNotFailed()
                .doesNotHaveBean(DataSource.class).doesNotHaveBean(SqlSessionFactory.class)
                .doesNotHaveBean(AgentMapper.class).doesNotHaveBean(MybatisPlusInterceptor.class)
                .doesNotHaveBean(Flyway.class));
    }

    @Test
    void mysqlAloneDoesNotLoadAgentPersistence() {
        admin.withPropertyValues("spring.profiles.active=mysql", "spring.datasource.url=jdbc:mysql://localhost:1/test")
                .run(context -> {
                    assertThat(context).hasNotFailed().hasSingleBean(DataSource.class)
                            .hasSingleBean(SqlSessionFactory.class).doesNotHaveBean(AgentMapper.class)
                            .doesNotHaveBean(MybatisPlusInterceptor.class).doesNotHaveBean(Flyway.class);
                    var configuration = context.getBean(SqlSessionFactory.class).getConfiguration();
                    assertThat(configuration.hasStatement(AGENT_MAPPER + ".createOrKeep")).isFalse();
                    assertThat(configuration.hasStatement(AGENT_MAPPER + ".findCreation")).isFalse();
                });
    }

    @Test
    void agentLoadsItsMapperAndOnePaginationInterceptor() {
        admin.withPropertyValues("spring.profiles.active=agent", "spring.datasource.url=jdbc:mysql://localhost:1/test",
                "spring.flyway.enabled=false", "agent.security.issuer=https://issuer.example.test",
                "agent.security.audience=agent-api", "agent.security.jwk-set-uri=https://issuer.example.test/keys")
                .run(context -> {
                    assertThat(context).hasNotFailed().hasSingleBean(AgentMapper.class)
                            .hasSingleBean(SqlSessionFactory.class).hasSingleBean(MybatisPlusInterceptor.class);
                    var configuration = context.getBean(SqlSessionFactory.class).getConfiguration();
                    assertThat(configuration.hasStatement(AGENT_MAPPER + ".createOrKeep")).isTrue();
                    assertThat(configuration.hasStatement(AGENT_MAPPER + ".findCreation")).isTrue();
                    assertThat(configuration.getInterceptors()).containsExactly(context.getBean(MybatisPlusInterceptor.class));
                });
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
