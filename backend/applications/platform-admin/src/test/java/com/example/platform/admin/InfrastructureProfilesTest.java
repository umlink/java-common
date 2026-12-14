package com.example.platform.admin;

import co.elastic.clients.elasticsearch.ElasticsearchClient;
import com.baomidou.mybatisplus.extension.plugins.MybatisPlusInterceptor;
import com.example.platform.admin.agent.controller.AgentController;
import com.example.platform.admin.product.controller.ProductController;
import com.example.platform.agent.AgentModule;
import com.example.platform.agent.mapper.AgentMapper;
import com.example.platform.agent.service.AgentCreationService;
import com.example.platform.product.ProductModule;
import com.example.platform.product.mapper.ProductMapper;
import javax.sql.DataSource;
import org.apache.ibatis.session.SqlSessionFactory;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.boot.test.context.ConfigDataApplicationContextInitializer;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.boot.test.context.runner.WebApplicationContextRunner;
import org.springframework.core.env.Environment;
import org.springframework.data.redis.core.StringRedisTemplate;

import static org.assertj.core.api.Assertions.assertThat;

class InfrastructureProfilesTest {
    private static final String AGENT_MAPPER = AgentMapper.class.getName();
    private final ApplicationContextRunner runner = new ApplicationContextRunner()
            .withInitializer(new ConfigDataApplicationContextInitializer())
            .withPropertyValues("spring.config.name=profile-test")
            .withUserConfiguration(TestApplication.class);
    private final WebApplicationContextRunner admin = new WebApplicationContextRunner()
            .withInitializer(new ConfigDataApplicationContextInitializer())
            .withUserConfiguration(AdminApplication.class);

    @TestConfiguration(proxyBeanMethods = false)
    @EnableAutoConfiguration
    static class TestApplication {}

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
                .doesNotHaveBean(AgentModule.class)
                .doesNotHaveBean(ProductModule.class).doesNotHaveBean(ProductController.class)
                .doesNotHaveBean(ProductMapper.class)
                .doesNotHaveBean(DataSource.class).doesNotHaveBean(SqlSessionFactory.class)
                .doesNotHaveBean(AgentController.class).doesNotHaveBean(AgentCreationService.class)
                .doesNotHaveBean(AgentMapper.class).doesNotHaveBean(MybatisPlusInterceptor.class)
                .doesNotHaveBean(Flyway.class));
    }

    @Test
    void mysqlAloneDoesNotLoadAgentPersistence() {
        admin.withPropertyValues("spring.profiles.active=mysql", "spring.datasource.url=jdbc:mysql://localhost:1/test")
                .run(context -> {
                    assertThat(context).hasNotFailed().hasSingleBean(DataSource.class)
                            .doesNotHaveBean(AgentModule.class)
                            .doesNotHaveBean(AgentController.class).doesNotHaveBean(AgentCreationService.class)
                            .hasSingleBean(SqlSessionFactory.class).doesNotHaveBean(AgentMapper.class)
                            .doesNotHaveBean(MybatisPlusInterceptor.class).doesNotHaveBean(Flyway.class);
                    var configuration = context.getBean(SqlSessionFactory.class).getConfiguration();
                    assertThat(configuration.hasStatement(AGENT_MAPPER + ".createOrKeep")).isFalse();
                    assertThat(configuration.hasStatement(AGENT_MAPPER + ".findCreation")).isFalse();
                });
    }

    @Test
    void agentModuleRegistersItsUseCaseWithoutAdminWeb() {
        runner.withUserConfiguration(AgentModule.class)
                .withPropertyValues("spring.profiles.active=agent,mysql",
                        "spring.datasource.url=jdbc:mysql://localhost:1/test", "spring.flyway.enabled=false")
                .run(context -> {
                    assertThat(context).hasNotFailed().hasSingleBean(AgentCreationService.class)
                            .hasSingleBean(AgentMapper.class).doesNotHaveBean(AgentController.class);
                    assertThat(context.getBean(SqlSessionFactory.class).getConfiguration()
                            .hasStatement(AGENT_MAPPER + ".createOrKeep")).isTrue();
                });
    }

    @Test
    void productDemoCanRunWithoutAgent() {
        admin.withPropertyValues("spring.profiles.active=product-demo", "spring.datasource.url=jdbc:mysql://localhost:1/test",
                "spring.flyway.enabled=false", "admin.security.issuer=https://issuer.example.test",
                "admin.security.audience=demo", "admin.security.jwk-set-uri=https://issuer.example.test/keys")
                .run(context -> {
                    assertThat(context).hasNotFailed().hasSingleBean(ProductController.class)
                            .hasSingleBean(ProductMapper.class).hasSingleBean(MybatisPlusInterceptor.class)
                            .doesNotHaveBean(AgentController.class).doesNotHaveBean(AgentMapper.class);
                    assertAdminMigrations(context.getEnvironment());
                    var configuration = context.getBean(SqlSessionFactory.class).getConfiguration();
                    assertThat(configuration.hasStatement(ProductMapper.class.getName() + ".list")).isTrue();
                    assertThat(configuration.hasStatement(AGENT_MAPPER + ".createOrKeep")).isFalse();
                });
    }

    @Test
    void agentLoadsItsMapperAndOnePaginationInterceptor() {
        admin.withPropertyValues("spring.profiles.active=agent", "spring.datasource.url=jdbc:mysql://localhost:1/test",
                "spring.flyway.enabled=false", "agent.security.issuer=https://issuer.example.test",
                "agent.security.audience=agent-api", "agent.security.jwk-set-uri=https://issuer.example.test/keys")
                .run(context -> {
                    assertThat(context).hasNotFailed().hasSingleBean(AgentModule.class).hasSingleBean(AgentMapper.class)
                            .hasSingleBean(AgentController.class).hasSingleBean(AgentCreationService.class)
                            .doesNotHaveBean(ProductController.class).doesNotHaveBean(ProductMapper.class)
                            .hasSingleBean(SqlSessionFactory.class).hasSingleBean(MybatisPlusInterceptor.class);
                    assertAdminMigrations(context.getEnvironment());
                    var configuration = context.getBean(SqlSessionFactory.class).getConfiguration();
                    assertThat(configuration.hasStatement(ProductMapper.class.getName() + ".list")).isFalse();
                    assertThat(configuration.hasStatement(AGENT_MAPPER + ".createOrKeep")).isTrue();
                    assertThat(configuration.hasStatement(AGENT_MAPPER + ".findCreation")).isTrue();
                    assertThat(configuration.getInterceptors()).containsExactly(context.getBean(MybatisPlusInterceptor.class));
                });
    }

    @Test
    void combinedModulesPreferAdminJwtSettingsAndShareOneDatabase() {
        admin.withPropertyValues("spring.profiles.active=product-demo,agent",
                "spring.datasource.url=jdbc:mysql://localhost:1/test", "spring.flyway.enabled=false",
                "ADMIN_JWT_ISSUER=https://issuer.example.test", "ADMIN_JWT_AUDIENCE=admin",
                "ADMIN_JWT_JWK_SET_URI=https://issuer.example.test/keys", "agent.security.audience=legacy")
                .run(context -> {
                    assertThat(context).hasNotFailed().hasSingleBean(AgentMapper.class)
                            .hasSingleBean(ProductMapper.class).hasSingleBean(SqlSessionFactory.class)
                            .hasSingleBean(MybatisPlusInterceptor.class);
                    var environment = context.getEnvironment();
                    assertAdminMigrations(environment);
                    assertThat(environment.getProperty("admin.security.audience")).isEqualTo("admin");
                });
    }

    private static void assertAdminMigrations(Environment environment) {
        assertThat(environment.getProperty("spring.flyway.locations", String[].class))
                .containsExactly("classpath:db/migration/agent", "classpath:db/migration/product");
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
