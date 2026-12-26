package com.example.platform.modules.agentdemo;

import com.baomidou.mybatisplus.extension.plugins.MybatisPlusInterceptor;
import com.example.platform.IsolatedTestContextLoader;
import com.example.platform.PlatformApplication;
import com.example.platform.modules.agentdemo.mapper.AgentMapper;
import javax.sql.DataSource;
import org.apache.ibatis.session.SqlSessionFactory;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.runner.WebApplicationContextRunner;

import static org.assertj.core.api.Assertions.assertThat;

class AgentProfilesTest {
    private static final String AGENT_MAPPER = AgentMapper.class.getName();
    private static final String PRODUCT_MAPPER = "com.example.platform.modules.productdemo.mapper.ProductMapper";
    private final WebApplicationContextRunner admin = new WebApplicationContextRunner()
            .withInitializer(IsolatedTestContextLoader::loadConfig)
            .withUserConfiguration(PlatformApplication.class);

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
                            .hasSingleBean(SqlSessionFactory.class).hasSingleBean(MybatisPlusInterceptor.class)
                            .doesNotHaveBean("productDemoController").doesNotHaveBean(PRODUCT_MAPPER);
                    assertThat(context.getEnvironment().getProperty("spring.flyway.locations"))
                            .isEqualTo("classpath:db/examples/agent");
                    var configuration = context.getBean(SqlSessionFactory.class).getConfiguration();
                    assertThat(configuration.hasStatement(PRODUCT_MAPPER + ".list")).isFalse();
                    assertThat(configuration.hasStatement(AGENT_MAPPER + ".createOrKeep")).isTrue();
                    assertThat(configuration.hasStatement(AGENT_MAPPER + ".findCreation")).isTrue();
                    assertThat(configuration.getInterceptors()).containsExactly(context.getBean(MybatisPlusInterceptor.class));
                });
    }
}
