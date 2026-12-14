package com.example.platform.modules.agentdemo;

import com.example.platform.modules.agentdemo.domain.AgentCreationKey;
import com.example.platform.modules.agentdemo.domain.AgentName;
import com.example.platform.modules.agentdemo.mapper.AgentMapper;
import com.example.platform.modules.agentdemo.service.AgentCreationService;
import com.example.platform.support.TestIssuer;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.mybatis.spring.SqlSessionTemplate;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;

class AgentTransactionIT extends AgentIntegrationSupport {
    private static final String MAPPER = AgentMapper.class.getName();
    @MockitoSpyBean SqlSessionTemplate sessions;
    @Autowired AgentCreationService service;
    @Autowired TransactionTemplate transaction;

    @Test
    void concurrentRequestsCommitOneAgent() throws Exception {
        String key = UUID.randomUUID().toString();
        String access = issuer.writer("racing-owner");
        var results = createConcurrently(key, access, "Concurrent", "Concurrent");
        assertThat(assertResult(results.get(0), 201, "OK"))
                .isEqualTo(assertResult(results.get(1), 201, "OK"));
        assertThat(rowCount(key)).isOne();
    }

    @Test
    void concurrentRequestsWithDifferentNamesKeepOnlyTheWinner() throws Exception {
        String key = UUID.randomUUID().toString();
        String access = issuer.writer("conflicting-owner");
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
        // Hold two independent transactions at the actual write, after authentication and connection checkout.
        var connections = ConcurrentHashMap.<Long>newKeySet();
        var ready = new CyclicBarrier(2);
        doAnswer(call -> {
            assertThat(TransactionSynchronizationManager.isActualTransactionActive()).isTrue();
            connections.add(sql.queryForObject("SELECT CONNECTION_ID()", Long.class));
            ready.await(10, TimeUnit.SECONDS);
            return call.callRealMethod();
        }).when(sessions).insert(eq(MAPPER + ".createOrKeep"), any());
        try (var executor = Executors.newFixedThreadPool(2)) {
            var first = executor.submit(() -> create(key, firstName, access));
            var second = executor.submit(() -> create(key, secondName, access));
            var results = List.of(first.get(15, TimeUnit.SECONDS), second.get(15, TimeUnit.SECONDS));
            assertThat(connections).hasSize(2);
            return results;
        }
    }

    @Test
    void failedReadAfterInsertRollsBackTheServiceTransaction() {
        var key = new AgentCreationKey(UUID.randomUUID().toString());
        String owner = "rollback-owner";
        var failure = new DataAccessResourceFailureException("Simulated read failure after insert");
        doAnswer(call -> {
            assertThat(rowCount(key.value())).isOne();
            throw failure;
        }).doCallRealMethod().when(sessions).selectOne(eq(MAPPER + ".findCreation"), any());

        // No outer test transaction: the service must roll back its own insert.
        assertThatThrownBy(() -> service.create(TestIssuer.ISSUER, owner, key, new AgentName("First")))
                .isSameAs(failure);
        assertThat(rowCount(key.value())).isZero();
        service.create(TestIssuer.ISSUER, owner, key, new AgentName("Second"));
        assertThat(rowCount(key.value())).isOne();
    }

    @Test
    void rolledBackCreationCanBeRetried() {
        var key = new AgentCreationKey(UUID.randomUUID().toString());
        transaction.executeWithoutResult(tx -> {
            service.create(TestIssuer.ISSUER, "retry-owner", key, new AgentName("First"));
            tx.setRollbackOnly();
        });
        assertThat(rowCount(key.value())).isZero();
        service.create(TestIssuer.ISSUER, "retry-owner", key, new AgentName("Second"));
        assertThat(rowCount(key.value())).isOne();
    }
}
