package com.example.platform.admin.agent;

import com.baomidou.mybatisplus.extension.plugins.MybatisPlusInterceptor;
import com.example.platform.admin.AdminApplication;
import com.example.platform.admin.IsolatedTestEnvironment;
import com.example.platform.admin.agent.controller.AgentController;
import com.example.platform.agent.AgentModule;
import com.example.platform.agent.mapper.AgentMapper;
import com.example.platform.agent.service.AgentCreationService;
import javax.sql.DataSource;
import org.apache.ibatis.session.SqlSessionFactory;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.boot.test.context.ConfigDataApplicationContextInitializer;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.boot.test.context.runner.WebApplicationContextRunner;

import static org.assertj.core.api.Assertions.assertThat;

class AgentProfilesTest {
    private static final String AGENT_MAPPER = AgentMapper.class.getName();
    private final ApplicationContextRunner runner = new ApplicationContextRunner()
            .withInitializer(new IsolatedTestEnvironment())
            .withInitializer(new ConfigDataApplicationContextInitializer())
            .withPropertyValues("spring.config.name=profile-test")
            .withUserConfiguration(TestApplication.class);
    private final WebApplicationContextRunner admin = new WebApplicationContextRunner()
            .withInitializer(new IsolatedTestEnvironment())
            .withInitializer(new ConfigDataApplicationContextInitializer())
            .withUserConfiguration(AdminApplication.class);

    @TestConfiguration(proxyBeanMethods = false)
    @EnableAutoConfiguration
    static class TestApplication {}

    @Test
    void defaultAdminDoesNotAssemblePersistence() {
        admin.run(context -> assertThat(context).hasNotFailed()
                .doesNotHaveBean(AgentModule.class)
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
    void agentLoadsItsMapperAndOnePaginationInterceptor() {
        admin.withPropertyValues("spring.profiles.active=agent", "spring.datasource.url=jdbc:mysql://localhost:1/test",
                "spring.flyway.enabled=false", "agent.security.issuer=https://issuer.example.test",
                "agent.security.audience=agent-api", "agent.security.jwk-set-uri=https://issuer.example.test/keys")
                .run(context -> {
                    assertThat(context).hasNotFailed().hasSingleBean(AgentModule.class).hasSingleBean(AgentMapper.class)
                            .hasSingleBean(AgentController.class).hasSingleBean(AgentCreationService.class)
                            .hasSingleBean(SqlSessionFactory.class).hasSingleBean(MybatisPlusInterceptor.class);
                    assertThat(context.getEnvironment().getProperty("spring.flyway.locations"))
                            .isEqualTo("classpath:db/migration");
                    var configuration = context.getBean(SqlSessionFactory.class).getConfiguration();
                    assertThat(configuration.hasStatement(AGENT_MAPPER + ".createOrKeep")).isTrue();
                    assertThat(configuration.hasStatement(AGENT_MAPPER + ".findCreation")).isTrue();
                    assertThat(configuration.getInterceptors()).containsExactly(context.getBean(MybatisPlusInterceptor.class));
                });
    }
}
