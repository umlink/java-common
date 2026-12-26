package com.example.platform.h5;

import java.io.IOException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.ConfigDataApplicationContextInitializer;
import org.springframework.boot.test.context.runner.WebApplicationContextRunner;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.ApplicationContext;
import org.springframework.util.ClassUtils;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerMapping;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
class H5ApplicationTest {
    @ParameterizedTest
    @CsvSource({
            "mysql,com.mysql.cj.jdbc.Driver,spring.datasource.url,jdbc:mysql://127.0.0.1:1/test,dataSource",
            "redis,io.lettuce.core.RedisClient,spring.data.redis.host,127.0.0.1,stringRedisTemplate",
            "elasticsearch,co.elastic.clients.elasticsearch.ElasticsearchClient,spring.elasticsearch.uris,http://127.0.0.1:1,elasticsearchClient"
    })
    void clientsRequireTheSelectedDependencyAndAnExplicitEndpoint(String profile, String client, String key,
                                                                   String value, String bean) {
        var runner = new WebApplicationContextRunner().withInitializer(new ConfigDataApplicationContextInitializer())
                .withUserConfiguration(H5Application.class)
                .withPropertyValues("spring.profiles.active=" + profile);
        if (installed(client)) {
            runner.withPropertyValues(key + "=").run(context -> assertThat(context.getStartupFailure())
                    .hasStackTraceContaining("Configure an explicit endpoint:").hasStackTraceContaining(key));
            runner.withPropertyValues(key + "=" + value).run(context ->
                    assertThat(context).hasNotFailed().hasBean(bean));
        } else {
            runner.withPropertyValues(key + "=" + value).run(context ->
                    assertThat(context.getStartupFailure()).hasStackTraceContaining(missing(profile)));
        }
    }

    @Test
    void storageRequiresItsOwnDependencyAndConfiguration() {
        var runner = new WebApplicationContextRunner().withUserConfiguration(H5Application.class);
        boolean storage = installed("com.example.platform.infrastructure.storage.ObjectStorage");
        runner.withPropertyValues("platform.storage.enabled=true", "platform.storage.endpoint=").run(context ->
                assertThat(context.getStartupFailure()).hasStackTraceContaining(
                        storage ? "Storage requires HTTPS origins" : missing("storage")));
        runner.withPropertyValues("platform.storage.enabled=1").run(context ->
                assertThat(context.getStartupFailure()).hasStackTraceContaining(
                        storage ? "No bean configured for storage" : missing("storage")));
    }

    private static String missing(String feature) {
        return installed("com.example.platform.infrastructure.InfrastructureSettings")
                ? "Missing dependency for " + feature : "-Ph5-middleware";
    }

    private static boolean installed(String type) {
        return ClassUtils.isPresent(type, H5ApplicationTest.class.getClassLoader());
    }

    @Test
    void defaultApplicationIsHealthyWithoutMiddleware(@Autowired MockMvc mvc) throws Exception {
        mvc.perform(get("/actuator/health"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("UP"));
    }

    @Test
    void h5ClasspathExcludesAdminAndExamples(@Autowired ApplicationContext context) throws IOException {
        assertThat(context.getResources("classpath*:com/example/platform/admin/**/*.class")).isEmpty();
        assertThat(context.getResources("classpath*:db/examples/**/*.sql")).isEmpty();
    }

    @Test
    void adminCreationRouteIsAbsent(@Autowired @Qualifier("requestMappingHandlerMapping")
                                    RequestMappingHandlerMapping mappings) {
        assertThat(mappings.getHandlerMethods().keySet())
                .flatExtracting(mapping -> mapping.getPatternValues())
                .doesNotContain("/api/agent/admin/agents");
    }

    @Test
    void documentationRequiresOptIn(@Autowired MockMvc mvc) throws Exception {
        mvc.perform(get("/v3/api-docs")).andExpect(status().isUnauthorized());
        mvc.perform(get("/swagger-ui/index.html")).andExpect(status().isUnauthorized());
    }
}
