package com.example.platform.admin;

import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Path;
import java.time.Duration;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.assertj.core.api.Assertions.assertThat;

class PackagedAdminSmokeIT {
    @Test
    void startsWithoutBusinessProfilesOrExternalConfiguration(@TempDir Path directory) throws Exception {
        try (var server = new PackagedAdminServer(directory, Map.of());
             var client = HttpClient.newHttpClient()) {
            var request = HttpRequest.newBuilder(server.awaitAddress().resolve("/actuator/health/readiness"))
                    .timeout(Duration.ofSeconds(10)).build();
            var response = client.send(request, HttpResponse.BodyHandlers.ofString());
            assertThat(response.statusCode()).isEqualTo(200);
            assertThat(response.body()).contains("\"status\":\"UP\"");
        }
    }
}
