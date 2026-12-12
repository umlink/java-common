package com.example.platform.user.config;

import java.security.interfaces.RSAPrivateKey;
import java.security.interfaces.RSAPublicKey;
import java.time.Instant;
import java.util.List;
import org.springframework.security.oauth2.jose.jws.SignatureAlgorithm;
import org.springframework.security.oauth2.jwt.JwsHeader;
import org.springframework.security.oauth2.jwt.JwtClaimsSet;
import org.springframework.security.oauth2.jwt.JwtEncoderParameters;
import org.springframework.security.oauth2.jwt.NimbusJwtEncoder;

public final class H5TokenIssuer {
    private final H5AuthSettings settings;
    private final RSAPublicKey publicKey;
    private final NimbusJwtEncoder encoder;

    H5TokenIssuer(H5AuthSettings settings, RSAPrivateKey privateKey, RSAPublicKey publicKey) {
        if (privateKey == null || publicKey == null || publicKey.getModulus().bitLength() < 2048
                || !publicKey.getModulus().equals(privateKey.getModulus())) {
            throw new IllegalArgumentException("H5 requires a matching RSA key pair of at least 2048 bits");
        }
        this.settings = settings;
        this.publicKey = publicKey;
        this.encoder = NimbusJwtEncoder.withKeyPair(publicKey, privateKey).build();
    }

    public RSAPublicKey publicKeyFor(String issuer, String audience) {
        if (!settings.issuer().equals(issuer) || !settings.audience().equals(audience)) {
            throw new IllegalArgumentException("Chat and local H5 auth issuer/audience must match");
        }
        return publicKey;
    }

    public String issue(String userId) {
        Instant now = Instant.now();
        var claims = JwtClaimsSet.builder().issuer(settings.issuer()).audience(List.of(settings.audience()))
                .subject(userId).issuedAt(now).expiresAt(now.plus(H5AuthSettings.ACCESS_TTL)).build();
        return encoder.encode(JwtEncoderParameters.from(JwsHeader.with(SignatureAlgorithm.RS256).build(), claims))
                .getTokenValue();
    }
}
