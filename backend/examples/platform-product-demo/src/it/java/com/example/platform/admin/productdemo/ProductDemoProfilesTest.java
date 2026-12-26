package com.example.platform.admin.productdemo;

import com.baomidou.mybatisplus.extension.plugins.MybatisPlusInterceptor;
import com.example.platform.admin.AdminApplication;
import com.example.platform.admin.IsolatedTestEnvironment;
import com.example.platform.admin.productdemo.controller.ProductController;
import com.example.platform.productdemo.ProductDemoModule;
import com.example.platform.productdemo.mapper.ProductMapper;
import java.util.List;
import org.apache.ibatis.session.SqlSessionFactory;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.boot.test.context.ConfigDataApplicationContextInitializer;
import org.springframework.boot.test.context.runner.WebApplicationContextRunner;
import org.springframework.core.env.Environment;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.util.ClassUtils;
import tools.jackson.databind.ObjectMapper;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class ProductDemoProfilesTest {
    private final WebApplicationContextRunner admin = new WebApplicationContextRunner()
            .withInitializer(new IsolatedTestEnvironment())
            .withInitializer(new ConfigDataApplicationContextInitializer())
            .withUserConfiguration(AdminApplication.class)
            .withPropertyValues("DEMO_DB_URL=jdbc:mysql://localhost:1/test");

    @Test
    void installingTheExampleDoesNotEnableIt() {
        admin.run(context -> assertThat(context).hasNotFailed().doesNotHaveBean(ProductDemoModule.class)
                .doesNotHaveBean(ProductController.class).doesNotHaveBean(ProductMapper.class));
    }

    static String[] businessProfiles() {
        return ClassUtils.isPresent("com.example.platform.agent.AgentModule", ProductDemoProfilesTest.class.getClassLoader())
                ? new String[]{"admin-business", "agent"} : new String[]{"admin-business"};
    }

    @ParameterizedTest
    @MethodSource("businessProfiles")
    void otherProfilesDoNotLoadDemoTablesOrStatements(String profile) {
        admin.withPropertyValues("spring.profiles.active=" + profile, "spring.datasource.url=jdbc:mysql://localhost:1/test",
                "spring.flyway.enabled=false", "admin.security.issuer=https://issuer.example.test",
                "admin.security.audience=demo", "admin.security.jwk-set-uri=https://issuer.example.test/keys")
                .run(context -> {
                    assertThat(context).hasNotFailed().doesNotHaveBean(ProductController.class).doesNotHaveBean(ProductMapper.class);
                    assertThat(context.getEnvironment().getProperty("spring.flyway.locations"))
                            .isEqualTo("classpath:db/migration");
                    assertThat(context.getBean(SqlSessionFactory.class).getConfiguration()
                            .hasStatement(ProductMapper.class.getName() + ".list")).isFalse();
                });
    }

    @Test
    void productDemoCanRunWithoutAgent() {
        admin.withPropertyValues("spring.profiles.active=product-demo",
                "spring.flyway.enabled=false", "admin.security.issuer=https://issuer.example.test",
                "admin.security.audience=demo", "admin.security.jwk-set-uri=https://issuer.example.test/keys")
                .run(context -> {
                    assertThat(context).hasNotFailed().hasSingleBean(ProductController.class)
                            .hasSingleBean(ProductMapper.class).hasSingleBean(MybatisPlusInterceptor.class)
                            .doesNotHaveBean("agentController").doesNotHaveBean("agentMapper");
                    assertDemoMigrations(context.getEnvironment());
                    var configuration = context.getBean(SqlSessionFactory.class).getConfiguration();
                    assertThat(configuration.hasStatement(ProductMapper.class.getName() + ".list")).isTrue();
                    assertThat(configuration.hasStatement("com.example.platform.agent.mapper.AgentMapper.createOrKeep")).isFalse();
                });
    }

    @ParameterizedTest
    @MethodSource("businessProfiles")
    void enabledModulesShareDatabaseAndPublishOnlyInstalledRoutes(String profile) {
        admin.withPropertyValues("spring.profiles.active=product-demo,docs," + profile,
                "spring.flyway.enabled=false",
                "ADMIN_JWT_ISSUER=https://issuer.example.test", "ADMIN_JWT_AUDIENCE=admin",
                "ADMIN_JWT_JWK_SET_URI=https://issuer.example.test/keys", "agent.security.audience=legacy")
                .run(context -> {
                    assertThat(context).hasNotFailed().hasSingleBean(ProductMapper.class).hasSingleBean(SqlSessionFactory.class)
                            .hasSingleBean(MybatisPlusInterceptor.class);
                    var factory = context.getBean(SqlSessionFactory.class);
                    assertThat(factory.getConfiguration().getMapperRegistry().getMappers())
                            .extracting(Class::getSimpleName).containsExactlyInAnyOrderElementsOf(
                                    profile.equals("agent") ? List.of("AgentMapper", "ProductMapper")
                                            : List.of("ProductMapper"));
                    var mvc = MockMvcBuilders.webAppContextSetup(context).build();
                    var response = mvc.perform(get("/v3/api-docs")).andExpect(status().isOk()).andReturn().getResponse();
                    var paths = context.getBean(ObjectMapper.class).readTree(response.getContentAsByteArray()).path("paths");
                    assertThat(paths.has("/api/product/admin/products")).isTrue();
                    assertThat(paths.has("/api/agent/admin/agents")).isEqualTo(profile.equals("agent"));
                    var environment = context.getEnvironment();
                    assertDemoMigrations(environment);
                    assertThat(environment.getProperty("admin.security.audience")).isEqualTo("admin");
                });
    }

    private static void assertDemoMigrations(Environment environment) {
        assertThat(environment.getProperty("spring.flyway.locations", String[].class))
                .containsExactly("classpath:db/migration", "classpath:db/examples/productdemo");
    }
}
