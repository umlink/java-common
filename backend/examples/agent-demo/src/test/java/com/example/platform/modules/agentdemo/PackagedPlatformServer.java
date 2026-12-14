package com.example.platform.modules.agentdemo;

import java.io.IOException;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.regex.Pattern;

import static org.assertj.core.api.Assertions.assertThat;

/** Owns the child JVM and its output pipe for the packaged-JAR integration test. */
final class PackagedPlatformServer implements AutoCloseable {
    private final Process app;
    private final CompletableFuture<String> firstPostLog = new CompletableFuture<>();

    PackagedPlatformServer(Path workingDirectory, Map<String, String> environment) throws IOException {
        Path jar = Path.of(System.getProperty("app.jar")).toAbsolutePath();
        assertThat(jar).isRegularFile();
        Path config = Files.createDirectory(workingDirectory.resolve("config"));
        Files.writeString(config.resolve("application.yml"), """
                spring:
                  profiles:
                    active: [agent]
                platform:
                  api:
                    prefix: /edge
                    modules:
                      agent: assistants
                """);
        String java = Path.of(System.getProperty("java.home"), "bin", "java").toString();
        // Windows can retain a working-directory handle after a child exits. Keep it outside JUnit's temp tree.
        var builder = new ProcessBuilder(java, "-Djdk.net.unixdomain.tmpdir=" + jar.getParent(), "-jar", jar.toString(),
                "--spring.config.location=classpath:/," + config.toUri(), "--server.address=127.0.0.1", "--server.port=0")
                .directory(jar.getParent().toFile());
        configureEnvironment(builder.environment(), environment);
        app = builder.redirectErrorStream(true).start();
    }

    static void configureEnvironment(Map<String, String> inherited, Map<String, String> settings) {
        // Keep OS paths for the child JVM. Spring and JVM overrides could redirect migrations or writes.
        inherited.keySet().retainAll(Set.of("SystemRoot", "SYSTEMROOT", "TEMP", "TMP", "TMPDIR"));
        inherited.putAll(settings);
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
                    if (line.contains("HTTP request completed") && line.contains("\"method\":\"POST\"")) {
                        firstPostLog.complete(line);
                    }
                    var match = port.matcher(line);
                    if (match.find()) {
                        address.complete(URI.create("http://127.0.0.1:" + match.group(1)));
                    }
                }
                address.completeExceptionally(new IllegalStateException("Application JVM exited: " + lastLine));
            } catch (IOException ex) {
                address.completeExceptionally(ex);
            }
        });
        return address.get(60, TimeUnit.SECONDS);
    }

    String awaitFirstPostLog() throws Exception {
        return firstPostLog.get(5, TimeUnit.SECONDS);
    }

    @Override
    public void close() throws InterruptedException {
        app.destroy();
        if (!app.waitFor(5, TimeUnit.SECONDS)) {
            assertThat(app.destroyForcibly().waitFor(10, TimeUnit.SECONDS)).as("Application JVM exited").isTrue();
        }
    }
}
