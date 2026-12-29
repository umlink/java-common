package com.example.platform.support;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.concurrent.TimeUnit;

/** Optional local demo. Only the test classpath can issue these tokens. */
public final class LocalProcurementIssuer {
    private LocalProcurementIssuer() {}

    public static void main(String[] args) throws Exception {
        var dir = Files.createDirectories(Path.of("target", "procurement-local"));
        var token = dir.resolve("access.jwt");
        var settings = dir.resolve("issuer.properties");
        try (var issuer = new TestIssuer()) {
            var expires = Instant.now().plus(1, ChronoUnit.HOURS);
            var jwt = issuer.token("local-buyer", "procurement.demo", TestIssuer.ISSUER, "procurement-web", expires);
            token.toFile().deleteOnExit();
            settings.toFile().deleteOnExit();
            Files.writeString(token, jwt);
            Files.writeString(settings, """
                    server.address=127.0.0.1
                    admin.security.issuer=%s
                    admin.security.audience=procurement-web
                    admin.security.jwk-set-uri=%s
                    """.formatted(TestIssuer.ISSUER, issuer.keysUrl()));
            System.out.printf("Local JWKS ready. Access token in %s expires at %s.%n", token, expires);
            TimeUnit.HOURS.sleep(1);
        }
    }
}
