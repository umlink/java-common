package com.example.platform.modules.productdemo.web.admin;

import com.baomidou.mybatisplus.extension.plugins.MybatisPlusInterceptor;
import com.example.platform.IsolatedTestContextLoader;
import com.example.platform.PlatformApplication;
import com.example.platform.modules.agentdemo.mapper.AgentMapper;
import com.example.platform.modules.agentdemo.web.admin.controller.AgentController;
import com.example.platform.modules.productdemo.ProductDemoModule;
import com.example.platform.modules.productdemo.mapper.ProductMapper;
import com.example.platform.modules.productdemo.web.admin.controller.ProductController;
import org.apache.ibatis.session.SqlSessionFactory;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.runner.WebApplicationContextRunner;
import org.springframework.core.env.Environment;

import static org.assertj.core.api.Assertions.assertThat;

class ProductDemoProfilesTest {
    private final WebApplicationContextRunner admin = new WebApplicationContextRunner()
            .withInitializer(IsolatedTestContextLoader::loadConfig)
            .withUserConfiguration(PlatformApplication.class);

    @Test
    void installingTheExampleDoesNotEnableIt() {
        admin.run(context -> assertThat(context).hasNotFailed().doesNotHaveBean(ProductDemoModule.class)
                .doesNotHaveBean(ProductController.class).doesNotHaveBean(ProductMapper.class));
    }

    @Test
    void agentAloneDoesNotLoadDemoTablesOrStatements() {
        admin.withPropertyValues("spring.profiles.active=agent", "spring.datasource.url=jdbc:mysql://localhost:1/test",
                "spring.flyway.enabled=false", "admin.security.issuer=https://issuer.example.test",
                "admin.security.audience=demo", "admin.security.jwk-set-uri=https://issuer.example.test/keys")
                .run(context -> {
                    assertThat(context).hasNotFailed().doesNotHaveBean(ProductController.class).doesNotHaveBean(ProductMapper.class);
                    assertThat(context.getEnvironment().getProperty("spring.flyway.locations"))
                            .isEqualTo("classpath:db/examples/agent");
                    assertThat(context.getBean(SqlSessionFactory.class).getConfiguration()
                            .hasStatement(ProductMapper.class.getName() + ".list")).isFalse();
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
                    assertDemoMigrations(context.getEnvironment());
                    var configuration = context.getBean(SqlSessionFactory.class).getConfiguration();
                    assertThat(configuration.hasStatement(ProductMapper.class.getName() + ".list")).isTrue();
                    assertThat(configuration.hasStatement(AgentMapper.class.getName() + ".createOrKeep")).isFalse();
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
                    assertDemoMigrations(environment);
                    assertThat(environment.getProperty("admin.security.audience")).isEqualTo("admin");
                });
    }

    private static void assertDemoMigrations(Environment environment) {
        assertThat(environment.getProperty("spring.flyway.locations", String[].class))
                .containsExactly("classpath:db/examples/agent", "classpath:db/examples/product");
    }
}
