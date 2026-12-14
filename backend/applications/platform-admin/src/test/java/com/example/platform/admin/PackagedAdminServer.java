package com.example.platform.admin;

import java.io.IOException;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.regex.Pattern;

import static org.assertj.core.api.Assertions.assertThat;

/** Owns the child JVM and its output pipe for the packaged-JAR integration test. */
final class PackagedAdminServer implements AutoCloseable {
    private final Process app;

    PackagedAdminServer(Path workingDirectory, Map<String, String> environment) throws IOException {
        app = command(workingDirectory, environment).start();
    }

    private static ProcessBuilder command(Path workingDirectory, Map<String, String> environment) throws IOException {
        Path jar = Path.of(System.getProperty("admin.jar")).toAbsolutePath();
        assertThat(jar).isRegularFile();
        Path config = Files.createDirectory(workingDirectory.resolve("config"));
        Files.writeString(config.resolve("application.yml"), """
                spring:
                  profiles:
                    active: [agent]
                admin:
                  security:
                    read-timeout: 750ms
                agent:
                  security:
                    allow-http-loopback: true
                platform:
                  api:
                    prefix: /edge
                    modules:
                      agent: assistants
                """);
        String java = Path.of(System.getProperty("java.home"), "bin", "java").toString();
        // The isolated environment has no TEMP. Use the test directory and honor the build's JDK socket path.
        String temp = workingDirectory.toAbsolutePath().toString();
        String sockets = System.getProperty("jdk.net.unixdomain.tmpdir", temp);
        var builder = new ProcessBuilder(java, "-Djava.io.tmpdir=" + temp, "-Djdk.net.unixdomain.tmpdir=" + sockets,
                "-jar", jar.toString(), "--server.address=127.0.0.1", "--server.port=0")
                .directory(workingDirectory.toFile());
        // Inherited Spring settings can redirect writes or Flyway away from the validated test database.
        builder.environment().clear();
        builder.environment().putAll(environment);
        return builder.redirectErrorStream(true);
    }

    static void assertStartupFailure(Path directory, Map<String, String> environment, String reason) throws Exception {
        Path output = directory.resolve("startup.log");
        var process = command(directory, environment).redirectOutput(output.toFile()).start();
        try {
            assertThat(process.waitFor(60, TimeUnit.SECONDS)).as("Admin must exit on startup failure").isTrue();
            assertThat(process.exitValue()).isNotZero();
            assertThat(Files.readString(output)).contains(reason).doesNotContain("Tomcat started on port");
        } finally {
            if (process.isAlive()) {
                process.destroyForcibly().waitFor(10, TimeUnit.SECONDS);
            }
        }
    }

    URI awaitAddress() throws Exception {
        // Read the port assigned by the OS and drain the pipe until exit so the child never blocks on logging.
        Pattern port = Pattern.compile("Tomcat started on port (\\d+)");
        var address = new CompletableFuture<URI>();
        Thread.startVirtualThread(() -> {
            try (var output = app.inputReader(StandardCharsets.UTF_8)) {
                String line;
                String lastLine = "";
                while ((line = output.readLine()) != null) {
                    lastLine = line;
                    var match = port.matcher(line);
                    if (match.find()) {
                        address.complete(URI.create("http://127.0.0.1:" + match.group(1)));
                    }
                }
                address.completeExceptionally(new IllegalStateException("Admin JVM exited: " + lastLine));
            } catch (IOException ex) {
                address.completeExceptionally(ex);
            }
        });
        return address.get(60, TimeUnit.SECONDS);
    }

    @Override
    public void close() throws InterruptedException {
        app.destroy();
        if (!app.waitFor(5, TimeUnit.SECONDS)) {
            assertThat(app.destroyForcibly().waitFor(10, TimeUnit.SECONDS)).as("Admin JVM exited").isTrue();
        }
    }
}
