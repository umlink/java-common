package com.example.platform.admin;

import com.example.platform.agent.domain.AgentName;
import com.example.platform.agent.domain.CreationKey;
import com.example.platform.agent.service.management.AgentCreationService;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.transaction.support.TransactionTemplate;

import static org.assertj.core.api.Assertions.assertThat;

class AgentCreationIT extends AgentIntegrationSupport {
    @Autowired AgentCreationService service;
    @Autowired TransactionTemplate transaction;

    @Test
    void replayAfterRenameReturnsOriginalIdAndRejectsDifferentInput() throws Exception {
        String key = UUID.randomUUID().toString();
        String access = writer("owner");
        var first = create(key, " Agent One ", access);
        String id = assertResult(first, 201, "OK");
        assertThat(id).isNotBlank();
        sql.update("UPDATE agent SET display_name = ? WHERE id = ?", "Renamed", id);
        var replay = create(key, "Agent One", access);
        assertThat(assertResult(replay, 201, "OK")).isEqualTo(id);
        assertThat(replay.getResponse().getHeader("X-Trace-Id")).isNotEqualTo(first.getResponse().getHeader("X-Trace-Id"));
        assertResult(create(key, "Other", access), 409, "IDEMPOTENCY_KEY_REUSED");
        assertThat(sql.queryForObject("SELECT display_name FROM agent WHERE id = ?", String.class, id)).isEqualTo("Renamed");
        assertThat(assertResult(create(key, "Other", writer("second-owner")), 201, "OK")).isNotEqualTo(id);
    }

    @Test
    void distinguishesTheSameSubjectAtDifferentIssuers() {
        var key = new CreationKey(UUID.randomUUID().toString());
        var name = new AgentName("Agent");
        String first = service.create(ISSUER, "owner", key, name);
        String second = service.create("https://other.example.test", "owner", key, name);
        assertThat(second).isNotEqualTo(first);
        assertThat(rowCount(key.value())).isEqualTo(2);
    }

    @Test
    void concurrentRequestsCommitOneAgent() throws Exception {
        String key = UUID.randomUUID().toString();
        String access = writer("racing-owner");
        var results = createConcurrently(key, access, "Concurrent", "Concurrent");
        assertThat(assertResult(results.get(0), 201, "OK"))
                .isEqualTo(assertResult(results.get(1), 201, "OK"));
        assertThat(rowCount(key)).isOne();
    }

    @Test
    void concurrentRequestsWithDifferentNamesKeepOnlyTheWinner() throws Exception {
        String key = UUID.randomUUID().toString();
        String access = writer("conflicting-owner");
        List<String> names = List.of("First name", "Second name");
        var results = createConcurrently(key, access, names.get(0), names.get(1));

        assertThat(results).extracting(result -> result.getResponse().getStatus()).containsExactlyInAnyOrder(201, 409);
        int winner = results.get(0).getResponse().getStatus() == 201 ? 0 : 1;
        String id = assertResult(results.get(winner), 201, "OK");
        assertThat(id).isNotBlank();
        assertResult(results.get(1 - winner), 409, "IDEMPOTENCY_KEY_REUSED");

        assertThat(rowCount(key)).isOne();
        assertThat(sql.queryForObject("SELECT creation_name FROM agent WHERE id = ? AND creation_key = ?",
                String.class, id, key)).isEqualTo(names.get(winner));
    }

    private List<MvcResult> createConcurrently(String key, String access, String firstName, String secondName)
            throws Exception {
        CountDownLatch ready = new CountDownLatch(2);
        CountDownLatch start = new CountDownLatch(1);
        try (var executor = Executors.newFixedThreadPool(2)) {
            List<Future<MvcResult>> requests = new ArrayList<>(2);
            for (String name : List.of(firstName, secondName)) {
                requests.add(executor.submit(() -> {
                    ready.countDown();
                    if (!start.await(10, TimeUnit.SECONDS)) {
                        throw new AssertionError("start barrier timed out");
                    }
                    return create(key, name, access);
                }));
            }
            assertThat(ready.await(10, TimeUnit.SECONDS)).isTrue();
            start.countDown();
            return List.of(requests.get(0).get(15, TimeUnit.SECONDS), requests.get(1).get(15, TimeUnit.SECONDS));
        }
    }

    @Test
    void rolledBackCreationCanBeRetried() {
        var key = new CreationKey(UUID.randomUUID().toString());
        transaction.executeWithoutResult(tx -> {
            service.create(ISSUER, "retry-owner", key, new AgentName("First"));
            tx.setRollbackOnly();
        });
        assertThat(rowCount(key.value())).isZero();
        service.create(ISSUER, "retry-owner", key, new AgentName("Second"));
        assertThat(rowCount(key.value())).isOne();
    }
}
