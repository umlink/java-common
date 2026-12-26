package com.example.platform.support;

import com.example.platform.IsolatedTestContextLoader;
import com.example.platform.infrastructure.examples.ExampleDatabaseConfig;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;

class ExampleDatabaseConfigTest {
    private static final String TEST_URL = "jdbc:mysql://127.0.0.1:1/design_test";
    private static final String OTHER = "jdbc:mysql://127.0.0.1:1/other";
    private final ApplicationContextRunner runner = new ApplicationContextRunner()
            .withInitializer(context -> IsolatedTestContextLoader.isolate(context.getEnvironment()))
            .withUserConfiguration(ExampleDatabaseConfig.class)
            .withPropertyValues("spring.datasource.url=" + TEST_URL);

    @Test
    void driverMustUseTheExactTestDatabaseBeforeConnecting() {
        ExampleIntegrationSupport.validateTestUrl(TEST_URL + "?connectTimeout=1000&useAffectedRows=true");
        assertThatIllegalArgumentException().isThrownBy(() -> ExampleIntegrationSupport.validateTestUrl(OTHER));
        for (String parameter : new String[]{"dbName=other", "DBNAME=other_test", "%64bName=other"}) {
            assertThatIllegalArgumentException()
                    .isThrownBy(() -> ExampleIntegrationSupport.validateTestUrl(TEST_URL + "?" + parameter))
                    .withMessageNotContaining(TEST_URL);
        }
    }

    @Test
    void dedicatedUrlCannotRedirectItselfThroughTheDriver() {
        String ambiguous = TEST_URL + "?dbName=other";
        runner.withPropertyValues("spring.profiles.active=product-demo", "DEMO_DB_URL=" + ambiguous,
                "spring.datasource.url=" + ambiguous).run(context ->
                assertThat(context.getStartupFailure()).hasMessageContaining("database named in the URL path")
                        .hasMessageNotContaining(TEST_URL));
    }

    @Test
    void legacyAgentOnlyUsesSpringWhenNoDedicatedUrlWasSupplied() {
        var agent = runner.withPropertyValues("spring.profiles.active=agent");
        agent.run(context -> assertThat(context).hasNotFailed());
        agent.withPropertyValues("AGENT_DB_URL=" + OTHER).run(context ->
                assertThat(context.getStartupFailure()).hasMessageContaining("AGENT_DB_URL"));
        agent.withPropertyValues("spring.flyway.url=" + OTHER).run(context ->
                assertThat(context.getStartupFailure()).hasMessageContaining("spring.flyway.url"));
    }

    @ParameterizedTest
    @ValueSource(strings = {"product-demo", "transaction-demo", "agent,product-demo,transaction-demo"})
    void demoProfilesAlwaysRequireTheirOwnTarget(String profiles) {
        var demo = runner.withPropertyValues("spring.profiles.active=" + profiles, "AGENT_DB_URL=" + OTHER);
        demo.run(context -> assertThat(context.getStartupFailure()).hasMessageContaining("DEMO_DB_URL"));
        demo.withPropertyValues("DEMO_DB_URL=" + TEST_URL, "spring.flyway.url=" + TEST_URL,
                "spring.datasource.type=com.zaxxer.hikari.HikariDataSource",
                "spring.datasource.hikari.maximum-pool-size=2").run(context -> assertThat(context).hasNotFailed());
    }

    @Test
    void alternativePoolCannotBypassTheHikariChecks() {
        runner.withPropertyValues("spring.profiles.active=product-demo", "DEMO_DB_URL=" + TEST_URL,
                        "spring.datasource.type=org.springframework.jdbc.datasource.DriverManagerDataSource")
                .run(context -> assertThat(context.getStartupFailure()).hasMessageContaining("spring.datasource.type"));
    }

    @ParameterizedTest
    @ValueSource(strings = {"spring.datasource.url", "spring.datasource.hikari.jdbcUrl", "spring.flyway.url",
            "spring.datasource.hikari.catalog", "spring.datasource.jndi-name", "spring.datasource.hikari.dataSourceJNDI",
            "spring.datasource.hikari.data-source-properties.dbName", "spring.flyway.schemas[0]",
            "spring.flyway.jdbc-properties.dbName", "spring.flyway.default-schema"})
    void rejectsOtherTargetsBeforeClientCreation(String key) {
        runner.withPropertyValues("spring.profiles.active=transaction-demo", "DEMO_DB_URL=" + TEST_URL, key + "=" + OTHER)
                .run(context -> assertThat(context.getStartupFailure()).isInstanceOf(IllegalStateException.class)
                        .hasMessageStartingWith("spring.")
                        .hasMessageNotContaining(TEST_URL).hasMessageNotContaining(OTHER));
    }

    @Test
    void regularPersistenceCanKeepASeparateMigrationUrl() {
        runner.withPropertyValues("spring.profiles.active=persistence", "spring.flyway.url=" + OTHER)
                .run(context -> assertThat(context).hasNotFailed());
    }
}
