package com.example.platform.admin.config;

import com.example.platform.admin.IsolatedTestEnvironment;
import java.util.stream.Stream;
import org.junit.jupiter.api.DynamicTest;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestFactory;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.test.context.ConfigDataApplicationContextInitializer;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.core.io.ClassPathResource;

import static org.assertj.core.api.Assertions.assertThat;

class DatabaseTargetConfigTest {
    private static final String DEDICATED = "jdbc:mysql://localhost:1/dedicated";
    private final ApplicationContextRunner runner = new ApplicationContextRunner()
            .withInitializer(new IsolatedTestEnvironment())
            .withUserConfiguration(DatabaseTargetConfig.class)
            .withPropertyValues("spring.profiles.active=admin-business", "spring.datasource.url=" + DEDICATED);

    @TestFactory
    Stream<DynamicTest> installedExamplesRequireTheirDedicatedDatabase() {
        return Stream.of("transaction-demo", "product-demo")
                .filter(profile -> new ClassPathResource(profile + ".yml").exists())
                .map(profile -> DynamicTest.dynamicTest(profile, () -> runner
                        .withInitializer(new ConfigDataApplicationContextInitializer())
                        .withPropertyValues("spring.profiles.active=" + profile, "DEMO_DB_URL=jdbc:mysql://localhost:1/demo")
                        .run(context -> assertThat(context.getStartupFailure())
                                .hasMessageContaining("spring.datasource.url must match admin.database.required-url"))));
    }

    @Test
    void separateFlywayTargetRemainsAvailableWithoutPinning() {
        runner.withPropertyValues("spring.flyway.url=jdbc:mysql://localhost:1/other")
                .run(context -> assertThat(context).hasNotFailed());
    }

    @Test
    void allowsPoolTuningAndTheSameMigrationTarget() {
        runner.withPropertyValues("admin.database.required-url=" + DEDICATED,
                "spring.datasource.hikari.maximum-pool-size=2", "spring.flyway.url=" + DEDICATED)
                .run(context -> assertThat(context).hasNotFailed());
    }

    @ParameterizedTest
    @ValueSource(strings = {"spring.datasource.url", "spring.datasource.hikari.jdbc-url",
            "spring.datasource.hikari.jdbcUrl", "spring.flyway.url", "spring.flyway.schemas[0]",
            "spring.flyway.default-schema", "spring.datasource.hikari.catalog", "spring.datasource.jndi-name",
            "spring.datasource.hikari.data-source-properties.databaseName", "spring.flyway.jdbc-properties.databaseName"})
    void rejectsOtherTargetsBeforeCreatingClients(String key) {
        runner.withPropertyValues("admin.database.required-url=" + DEDICATED, key + "=other")
                .run(context -> assertThat(context.getStartupFailure())
                        .hasMessageContaining("admin.database.required-url").hasMessageNotContaining(DEDICATED));
    }

    @Test
    void genericDatasourceCannotSubstituteForMissingDedicatedUrl() {
        runner.withPropertyValues("admin.database.required-url=").run(context ->
                assertThat(context.getStartupFailure()).hasMessageContaining("admin.database.required-url"));
    }
}
