package com.example.platform.admin;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.example.platform.agent.domain.AgentName;
import com.example.platform.agent.domain.CreationKey;
import com.example.platform.agent.service.management.AgentCreationService;
import io.micrometer.core.instrument.MeterRegistry;
import java.util.ArrayList;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.mybatis.spring.SqlSessionTemplate;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.transaction.support.TransactionTemplate;

import static org.assertj.core.api.Assertions.assertThat;

class AgentPersistenceIT extends AgentIntegrationSupport {
    @Autowired AgentCreationService service;
    @Autowired TransactionTemplate transaction;
    @Autowired SqlSessionTemplate sessions;

    @Test
    void recordsDatabaseAndJvmMetrics(@Autowired MeterRegistry metrics) {
        assertThat(sql.queryForObject("SELECT 1", Integer.class)).isOne();
        assertThat(metrics.get("hikaricp.connections.acquire").timer().count()).isPositive();
        assertThat(metrics.get("jvm.memory.used").tag("area", "heap").gauges()).isNotEmpty();
    }

    @Test
    void paginatesOnlyVisibleAgentsInStableOrder() {
        sessions.getConfiguration().addMapper(AgentPageMapper.class);
        var mapper = sessions.getMapper(AgentPageMapper.class);
        transaction.executeWithoutResult(status -> {
            status.setRollbackOnly();
            String subject = UUID.randomUUID().toString();
            var expectedIds = new ArrayList<String>();
            for (int index = 0; index < 101; index++) {
                expectedIds.add(service.create(ISSUER, subject, new CreationKey("row-" + index), new AgentName("Visible")));
            }
            expectedIds.sort(String::compareTo);
            var sameKey = new CreationKey("row-0");
            service.create(ISSUER, subject + "-other", sameKey, new AgentName("Other subject"));
            service.create("https://other.example.test", subject, sameKey, new AgentName("Other issuer"));

            var visible = Wrappers.lambdaQuery(AgentPageRow.class)
                    .select(AgentPageRow::getId)
                    .eq(AgentPageRow::getCreatorIssuer, ISSUER)
                    .eq(AgentPageRow::getCreatorSubject, subject)
                    .orderByAsc(AgentPageRow::getId);

            var first = mapper.selectPage(new Page<>(1, 2), visible);
            assertThat(first.getTotal()).isEqualTo(101);
            assertThat(first.getRecords()).extracting(AgentPageRow::getId).containsExactlyElementsOf(expectedIds.subList(0, 2));

            var next = mapper.selectPage(new Page<>(2, 2), visible);
            assertThat(next.getTotal()).isEqualTo(101);
            assertThat(next.getRecords()).extracting(AgentPageRow::getId).containsExactlyElementsOf(expectedIds.subList(2, 4));

            var beyondLast = mapper.selectPage(new Page<>(52, 2), visible);
            assertThat(beyondLast.getCurrent()).isEqualTo(52);
            assertThat(beyondLast.getTotal()).isEqualTo(101);
            assertThat(beyondLast.getRecords()).isEmpty();

            var capped = mapper.selectPage(new Page<>(1, 101), visible);
            assertThat(capped.getSize()).isEqualTo(100);
            assertThat(capped.getRecords()).hasSize(100);
        });
    }

    interface AgentPageMapper extends BaseMapper<AgentPageRow> {}

    @TableName("agent")
    static class AgentPageRow {
        @TableId(type = IdType.INPUT)
        private String id;
        private String creatorIssuer;
        private String creatorSubject;

        public String getId() {
            return id;
        }

        public String getCreatorIssuer() {
            return creatorIssuer;
        }

        public String getCreatorSubject() {
            return creatorSubject;
        }
    }
}
