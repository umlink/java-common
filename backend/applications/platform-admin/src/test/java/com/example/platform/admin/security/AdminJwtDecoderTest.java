package com.example.platform.admin.security;

import com.example.platform.admin.TestJwksServer;
import com.nimbusds.jose.JOSEException;
import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.crypto.RSASSASigner;
import com.nimbusds.jose.jwk.RSAKey;
import com.nimbusds.jose.jwk.gen.RSAKeyGenerator;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;
import java.time.Duration;
import java.time.Instant;
import java.util.Date;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.security.oauth2.jwt.BadJwtException;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.JwtException;
import org.springframework.security.oauth2.jwt.JwtValidationException;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class AdminJwtDecoderTest {
    private static final String ISSUER = "https://issuer.example.test";
    private static final String AUDIENCE = "agents";
    private TestJwksServer jwks;
    private JwtDecoder decoder;

    @BeforeEach
    void startIssuer() throws Exception {
        jwks = new TestJwksServer();
        decoder = new AdminJwtConfig().adminJwtDecoder(new AdminJwtProperties(
                ISSUER, AUDIENCE, jwks.uri(), true, Duration.ofSeconds(2), Duration.ofSeconds(3)));
    }

    @AfterEach
    void stopIssuer() {
        jwks.close();
    }

    @Test
    void signedTokensRequireAStableSubjectAndValidTimeWindow() throws Exception {
        var key = new RSAKeyGenerator(2048).keyID("current").generate();
        jwks.publish(key);
        String longestSubject = "s".repeat(255);
        assertEquals(longestSubject, decoder.decode(sign(key, claims().subject(longestSubject))).getSubject());
        assertThrows(JwtValidationException.class, () -> decoder.decode(sign(key, claims().subject(null))));
        assertThrows(JwtValidationException.class, () -> decoder.decode(sign(key, claims().subject(" "))));
        assertThrows(JwtValidationException.class, () -> decoder.decode(sign(key, claims().subject("s".repeat(256)))));
        assertThrows(JwtValidationException.class, () -> decoder.decode(sign(key, claims().expirationTime(null))));
        var future = claims().notBeforeTime(Date.from(Instant.now().plusSeconds(180)));
        assertThrows(JwtValidationException.class, () -> decoder.decode(sign(key, future)));
    }

    @Test
    void refreshesForNewKeyIdAndRejectsUnverifiableTokensDuringOutage() throws Exception {
        var first = new RSAKeyGenerator(2048).keyID("first").generate();
        var second = new RSAKeyGenerator(2048).keyID("second").generate();
        String initial = sign(first, claims());
        String rotated = sign(second, claims());
        jwks.publish(first);
        assertEquals("owner", decoder.decode(initial).getSubject());
        jwks.unavailable();
        assertEquals("owner", decoder.decode(initial).getSubject());
        assertThrows(JwtException.class, () -> decoder.decode(rotated));
        jwks.publish(second);
        assertEquals("owner", decoder.decode(rotated).getSubject());
        assertThrows(BadJwtException.class, () -> decoder.decode(initial));
    }

    private static JWTClaimsSet.Builder claims() {
        return new JWTClaimsSet.Builder().issuer(ISSUER).audience(AUDIENCE).subject("owner")
                .expirationTime(Date.from(Instant.now().plusSeconds(300)));
    }

    private static String sign(RSAKey key, JWTClaimsSet.Builder claims) throws JOSEException {
        var header = new JWSHeader.Builder(JWSAlgorithm.RS256).keyID(key.getKeyID()).build();
        var token = new SignedJWT(header, claims.build());
        token.sign(new RSASSASigner(key));
        return token.serialize();
    }
}
