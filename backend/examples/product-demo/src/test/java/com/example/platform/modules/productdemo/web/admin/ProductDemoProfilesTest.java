package com.example.platform.modules.productdemo.web.admin;

import com.baomidou.mybatisplus.extension.plugins.MybatisPlusInterceptor;
import com.example.platform.IsolatedTestContextLoader;
import com.example.platform.PlatformApplication;
import com.example.platform.modules.productdemo.ProductDemoModule;
import com.example.platform.modules.productdemo.mapper.ProductMapper;
import com.example.platform.modules.productdemo.web.admin.controller.ProductController;
import org.apache.ibatis.session.SqlSessionFactory;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.runner.WebApplicationContextRunner;

import static org.assertj.core.api.Assertions.assertThat;

class ProductDemoProfilesTest {
    private static final String AGENT_MAPPER = "com.example.platform.modules.agentdemo.mapper.AgentMapper";
    private final WebApplicationContextRunner admin = new WebApplicationContextRunner()
            .withInitializer(IsolatedTestContextLoader::loadConfig)
            .withUserConfiguration(PlatformApplication.class);

    @Test
    void installingTheExampleDoesNotEnableIt() {
        admin.run(context -> assertThat(context).hasNotFailed().doesNotHaveBean(ProductDemoModule.class)
                .doesNotHaveBean(ProductController.class).doesNotHaveBean(ProductMapper.class));
    }

    @Test
    void productDemoCanRunWithoutAgent() {
        admin.withPropertyValues("spring.profiles.active=product-demo", "DEMO_DB_URL=jdbc:mysql://localhost:1/test",
                "spring.flyway.enabled=false", "admin.security.issuer=https://issuer.example.test",
                "admin.security.audience=demo", "admin.security.jwk-set-uri=https://issuer.example.test/keys")
                .run(context -> {
                    assertThat(context).hasNotFailed().hasSingleBean(ProductController.class)
                            .hasSingleBean(ProductMapper.class).hasSingleBean(MybatisPlusInterceptor.class)
                            .doesNotHaveBean("agentDemoController").doesNotHaveBean(AGENT_MAPPER);
                    assertThat(context.getEnvironment().getProperty("spring.flyway.locations", String[].class))
                            .containsExactly("classpath:db/examples/agent", "classpath:db/examples/product");
                    var configuration = context.getBean(SqlSessionFactory.class).getConfiguration();
                    assertThat(configuration.hasStatement(ProductMapper.class.getName() + ".list")).isTrue();
                    assertThat(configuration.hasStatement(AGENT_MAPPER + ".createOrKeep")).isFalse();
                });
    }
}
