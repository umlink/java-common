package com.example.platform.modules.agentdemo;

import com.zaxxer.hikari.HikariDataSource;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.context.TestPropertySource;

import static org.assertj.core.api.Assertions.assertThat;

@TestPropertySource(properties = {
        "spring.datasource.hikari.maximum-pool-size=1",
        "spring.datasource.hikari.connection-timeout=1000"
})
class AgentInputValidationIT extends AgentIntegrationSupport {
    @Test
    void rejectsInvalidInputEvenWhenTheOnlyConnectionIsBusy(@Autowired HikariDataSource pool) throws Exception {
        String access = issuer.writer("validation-owner");
        String key = UUID.randomUUID().toString();
        String invalidKey = key + "/";

        // Borrow the only connection outside a transaction, so the request cannot reuse it.
        assertThat(pool.getMaximumPoolSize()).isOne();
        try (var held = pool.getConnection()) {
            var badName = create(key, " ", access);
            assertResult(badName, 400, "VALIDATION_FAILED");
            assertThat(json.readTree(badName.getResponse().getContentAsByteArray()).path("message").asString())
                    .isEqualTo("名称应为 1 至 120 个字符，且不能包含控制字符");
            assertResult(create(invalidKey, "Agent", access), 400, "VALIDATION_FAILED");
        }

        assertThat(rowCount(invalidKey)).isZero();
        assertThat(rowCount(key)).isZero();
        assertResult(create(key, "Agent", access), 201, "OK");
        assertThat(rowCount(key)).isOne();
    }
}
