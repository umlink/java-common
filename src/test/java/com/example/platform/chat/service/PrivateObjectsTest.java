package com.example.platform.chat.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.example.platform.chat.config.ChatCatalog;
import com.example.platform.chat.domain.ChatFailure;
import com.example.platform.chat.domain.ChatInputs.Stored;
import com.example.platform.chat.mapper.ChatInputMapper;
import com.sun.net.httpserver.HttpServer;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.net.InetSocketAddress;
import java.net.URI;
import java.time.Duration;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import javax.imageio.ImageIO;
import org.junit.jupiter.api.Test;

class PrivateObjectsTest {
    private static ChatCatalog config(String endpoint, String domain) {
        var storage = new ChatCatalog.Storage("chat-files", "us-east-1", URI.create(endpoint),
                URI.create(domain), "chat", "test-identity", "test-secret", Duration.ofSeconds(5));
        return new ChatCatalog(null, null, false, storage);
    }

    private static Stored image(LocalDateTime expiry) {
        return new Stored("id", "owner", null, "chat/uploads/random", "截图 1.png", "image/png", 128, "READY", expiry);
    }

    @Test
    void refusesPublicHttpAndSignsOnlyTheExpectedBrowserOrigin() {
        String endpoint = "http://rustfs:9000";
        assertThatThrownBy(() -> config(endpoint, "http://files.example.test"))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> config("http://storage.example.test", "https://files.example.test"))
                .isInstanceOf(IllegalArgumentException.class);
        var objects = new PrivateObjects(config(endpoint, "https://files.example.test"));
        try {
            var limit = LocalDateTime.now(ZoneOffset.UTC).plusSeconds(90);
            var access = objects.access(image(limit), "download");
            assertThat(access.url()).startsWith("https://files.example.test/chat-files/chat/uploads/random?")
                    .contains("X-Amz-Signature=", "response-content-disposition=", "%25E6%2588%25AA")
                    .doesNotContain("test-secret", "rustfs");
            assertThat(access.expiresAt()).isBeforeOrEqualTo(limit.toInstant(ZoneOffset.UTC));
            assertThatThrownBy(() -> objects.access(image(limit.minusMinutes(2)), "preview"))
                    .isInstanceOf(ChatFailure.class).hasMessage("NOT_FOUND");
        } finally {
            objects.close();
        }
    }

    @Test
    void cleanupRemovesBothObjectsOnlyAfterClaimingTheDraft() throws Exception {
        var requests = new CopyOnWriteArrayList<String>();
        var server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", exchange -> {
            requests.add(exchange.getRequestMethod() + " " + exchange.getRequestURI().getPath());
            exchange.sendResponseHeaders(204, -1);
            exchange.close();
        });
        server.start();
        var catalog = config("http://127.0.0.1:" + server.getAddress().getPort(), "https://files.example.test");
        var objects = new PrivateObjects(catalog);
        var mapper = mock(ChatInputMapper.class);
        var files = new ChatFiles(mapper, catalog, objects, null, null);
        try {
            when(mapper.expired()).thenReturn(List.of(image(LocalDateTime.now(ZoneOffset.UTC).minusMinutes(1))));
            when(mapper.markDeleting("id")).thenReturn(0, 1);
            files.cleanup();
            assertThat(requests).isEmpty();
            files.cleanup();
            assertThat(requests).containsExactly("DELETE /chat-files/chat/uploads/random.preview.png",
                    "DELETE /chat-files/chat/uploads/random");
            verify(mapper).removed("id");
        } finally {
            files.close();
            objects.close();
            server.stop(0);
        }
    }

    @Test
    void portraitPreviewPreservesAspectRatioAndTransparency() throws Exception {
        var files = new ChatFiles(null, null, null, null, null);
        try {
            var bytes = new ByteArrayOutputStream();
            ImageIO.write(new BufferedImage(400, 800, BufferedImage.TYPE_INT_ARGB), "png", bytes);
            var preview = ImageIO.read(new ByteArrayInputStream(files.image(bytes.toByteArray(), "image/png", false)));
            assertThat(preview.getWidth()).isEqualTo(320);
            assertThat(preview.getHeight()).isEqualTo(640);
            assertThat(preview.getColorModel().hasAlpha()).isTrue();
        } finally {
            files.close();
        }
    }
}
