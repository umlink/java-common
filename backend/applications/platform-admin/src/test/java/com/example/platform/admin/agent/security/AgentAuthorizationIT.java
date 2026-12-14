package com.example.platform.admin.agent.security;

import com.example.platform.admin.agent.AgentIntegrationSupport;
import com.nimbusds.jose.jwk.gen.RSAKeyGenerator;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class AgentAuthorizationIT extends AgentIntegrationSupport {
    @Test
    void retiredAdminPathDoesNotCreateAnAgent() throws Exception {
        String key = UUID.randomUUID().toString();
        assertResult(createAt("/api/admin/agents", key, "Retired route", writer("owner")), 401, "UNAUTHENTICATED");
        assertThat(rowCount(key)).isZero();
    }

    @Test
    void securityChainRejectsInvalidIdentityAndMissingPermissionBeforeWrites() throws Exception {
        String key = UUID.randomUUID().toString();
        Instant valid = Instant.now().plusSeconds(300);
        for (String invalid : List.of(
                token("user", "agent.write", ISSUER, "other", valid, rsa),
                token("user", "agent.write", "https://other.example.test", AUDIENCE, valid, rsa),
                token("user", "agent.write", ISSUER, AUDIENCE, Instant.now().minusSeconds(600), rsa),
                token("user", "agent.write", ISSUER, AUDIENCE, valid, new RSAKeyGenerator(2048).generate()))) {
            var rejected = create(key, "Agent", invalid);
            assertResult(rejected, 401, "UNAUTHENTICATED");
            assertThat(rejected.getResponse().getHeader("WWW-Authenticate")).startsWith("Bearer");
        }
        assertResult(create(key, "Agent", null), 401, "UNAUTHENTICATED");
        assertResult(create(key, "Agent", token("reader", null, ISSUER, AUDIENCE, valid, rsa)), 403, "FORBIDDEN");
        assertResult(create(key, "Agent", token("reader", "agent.read", ISSUER, AUDIENCE, valid, rsa)), 403, "FORBIDDEN");
        assertResult(create(key, " ", writer("owner")), 400, "VALIDATION_FAILED");
        assertThat(rowCount(key)).isZero();
    }
}
