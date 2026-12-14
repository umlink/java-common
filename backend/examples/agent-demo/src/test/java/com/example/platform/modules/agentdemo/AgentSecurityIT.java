package com.example.platform.modules.agentdemo;

import com.example.platform.support.TestIssuer;
import com.nimbusds.jose.jwk.RSAKey;
import com.nimbusds.jose.jwk.gen.RSAKeyGenerator;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;

import static com.example.platform.support.TestIssuer.AUDIENCE;
import static com.example.platform.support.TestIssuer.ISSUER;
import static org.assertj.core.api.Assertions.assertThat;

class AgentSecurityIT extends AgentIntegrationSupport {
    @Test
    void securityChainRejectsInvalidIdentityAndMissingPermissionBeforeWrites() throws Exception {
        String key = UUID.randomUUID().toString();
        Instant valid = Instant.now().plusSeconds(300);
        RSAKey otherKey = new RSAKeyGenerator(2048).generate();
        RSAKey sameId = new RSAKey.Builder(otherKey).keyID("integration").build();
        RSAKey unknownKey = new RSAKey.Builder(otherKey).keyID("unknown").build();
        for (String invalid : List.of(
                issuer.token("user", "agent.write", ISSUER, "other", valid),
                issuer.token("user", "agent.write", "https://other.example.test", AUDIENCE, valid),
                issuer.token("user", "agent.write", ISSUER, AUDIENCE, null),
                issuer.token(" ", "agent.write", ISSUER, AUDIENCE, valid),
                issuer.token("x".repeat(256), "agent.write", ISSUER, AUDIENCE, valid),
                issuer.token("user", "agent.write", ISSUER, AUDIENCE, Instant.now().minusSeconds(600)),
                TestIssuer.sign("user", "agent.write", ISSUER, AUDIENCE, valid, otherKey),
                TestIssuer.sign("user", "agent.write", ISSUER, AUDIENCE, valid, sameId),
                TestIssuer.sign("user", "agent.write", ISSUER, AUDIENCE, valid, unknownKey))) {
            var rejected = create(key, "Agent", invalid);
            assertResult(rejected, 401, "UNAUTHENTICATED");
            assertThat(rejected.getResponse().getHeader("WWW-Authenticate"))
                    .startsWith("Bearer ").contains("error=\"invalid_token\"");
        }
        var anonymous = create(key, "Agent", null);
        assertResult(anonymous, 401, "UNAUTHENTICATED");
        // Spring adds resource metadata. A missing token must not be reported as an invalid one.
        assertThat(anonymous.getResponse().getHeader("WWW-Authenticate"))
                .startsWith("Bearer resource_metadata=\"").doesNotContain("error=");

        var reader = create(key, "Agent", issuer.token("reader", "agent.read", ISSUER, AUDIENCE, valid));
        assertResult(reader, 403, "FORBIDDEN");
        assertThat(reader.getResponse().getHeader("WWW-Authenticate"))
                .startsWith("Bearer").contains("error=\"insufficient_scope\"");
        assertThat(rowCount(key)).isZero();
    }
}
