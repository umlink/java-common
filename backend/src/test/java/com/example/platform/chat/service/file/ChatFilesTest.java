package com.example.platform.chat.service.file;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

import com.example.platform.chat.config.ChatCatalog;
import com.example.platform.chat.config.ChatSettings;
import com.example.platform.chat.domain.ChatError;
import com.example.platform.chat.domain.ChatFailure;
import com.example.platform.chat.domain.ChatFileType;
import com.example.platform.chat.domain.ChatInputs;
import com.example.platform.chat.domain.ChatInputs.Stored;
import com.example.platform.chat.mapper.ChatInputMapper;
import com.example.platform.chat.redis.RedisChatQuota;
import com.example.platform.chat.service.file.ChatImageProcessor.Purpose;
import com.example.platform.chat.service.model.ChatModels;
import com.example.platform.chat.storage.ObjectStorage;
import com.example.platform.chat.storage.S3ObjectStorage;
import com.example.platform.chat.storage.S3Settings;
import com.sun.net.httpserver.HttpServer;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.net.InetSocketAddress;
import java.net.URI;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.time.Duration;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Random;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import javax.imageio.IIOImage;
import javax.imageio.ImageIO;
import javax.imageio.ImageWriteParam;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

class ChatFilesTest {
    private static ChatSettings settings() {
        var settings = mock(ChatSettings.class);
        when(settings.imageDecoders()).thenReturn(2);
        when(settings.uploadSlots()).thenReturn(1);
        return settings;
    }

    @Test
    void exifOrientationAppliesToPreviewAndModelInput() throws Exception {
        var source = new BufferedImage(80, 40, BufferedImage.TYPE_INT_RGB);
        for (int y = 0; y < 40; y++) {
            for (int x = 0; x < 80; x++) source.setRGB(x, y,
                    y < 20 ? (x < 40 ? 0xff0000 : 0x00ff00) : (x < 40 ? 0x0000ff : 0xffff00));
        }
        var jpeg = new ByteArrayOutputStream();
        ImageIO.write(source, "jpeg", jpeg);
        // Expected top-left, top-right, bottom-left, bottom-right colors for EXIF's eight orientations.
        int[][] corners = {{0, 1, 2, 3}, {1, 0, 3, 2}, {3, 2, 1, 0}, {2, 3, 0, 1},
                {0, 2, 1, 3}, {2, 0, 3, 1}, {3, 1, 2, 0}, {1, 3, 0, 2}};
        int[] colors = {0xff0000, 0x00ff00, 0x0000ff, 0xffff00};
        var images = new ChatImageProcessor(2);
        for (var order : List.of(ByteOrder.LITTLE_ENDIAN, ByteOrder.BIG_ENDIAN)) {
            for (int orientation = 1; orientation <= 8; orientation++) {
                byte[] original = jpegWithOrientation(jpeg.toByteArray(), orientation, order);
                byte[] untouched = original.clone();
                for (var purpose : Purpose.values()) {
                    var output = ImageIO.read(new ByteArrayInputStream(images.process(original, "image/jpeg", purpose)));
                    int width = orientation >= 5 ? 40 : 80;
                    int height = orientation >= 5 ? 80 : 40;
                    assertThat(output.getWidth()).as("orientation %s", orientation).isEqualTo(width);
                    assertThat(output.getHeight()).isEqualTo(height);
                    int[][] positions = {{5, 5}, {width - 6, 5}, {5, height - 6}, {width - 6, height - 6}};
                    for (int i = 0; i < positions.length; i++) {
                        int actual = output.getRGB(positions[i][0], positions[i][1]);
                        int expected = colors[corners[orientation - 1][i]];
                        for (int shift : new int[] {0, 8, 16}) {
                            assertThat(Math.abs(((actual >> shift) & 255) - ((expected >> shift) & 255)))
                                    .as("orientation %s corner %s", orientation, i).isLessThan(35);
                        }
                    }
                }
                assertThat(original).isEqualTo(untouched);
            }
        }
    }

    private static byte[] jpegWithOrientation(byte[] jpeg, int orientation, ByteOrder order) {
        var exif = ByteBuffer.allocate(36).order(order);
        exif.put(new byte[] {'E', 'x', 'i', 'f', 0, 0});
        exif.putShort(order == ByteOrder.LITTLE_ENDIAN ? (short) 0x4949 : (short) 0x4d4d);
        exif.putShort((short) 42).putInt(8).putShort((short) 1);
        exif.putShort((short) 274).putShort((short) 3).putInt(1).putShort((short) orientation).putShort((short) 0);
        exif.putInt(0);
        var result = ByteBuffer.allocate(jpeg.length + exif.position() + 4);
        result.put(jpeg, 0, 2).putShort((short) 0xffe1).putShort((short) (exif.position() + 2));
        result.put(exif.array(), 0, exif.position()).put(jpeg, 2, jpeg.length - 2);
        return result.array();
    }

    @Test
    void invalidOptionalExifDoesNotRejectAValidImage() throws Exception {
        var bytes = new ByteArrayOutputStream();
        ImageIO.write(new BufferedImage(80, 40, BufferedImage.TYPE_INT_RGB), "jpeg", bytes);
        var broken = jpegWithOrientation(bytes.toByteArray(), 6, ByteOrder.BIG_ENDIAN);
        broken[14] = 0;
        broken[15] = 0; // Invalid TIFF magic; the JPEG image itself remains decodable.
        var images = new ChatImageProcessor(2);
        for (var source : List.of(broken, jpegWithOrientation(bytes.toByteArray(), 9, ByteOrder.BIG_ENDIAN))) {
            var result = ImageIO.read(new ByteArrayInputStream(images.process(source, "image/jpeg", Purpose.UPLOAD_PREVIEW)));
            assertThat(result.getWidth()).isEqualTo(80);
            assertThat(result.getHeight()).isEqualTo(40);
        }
    }

    @Test
    void phonePhotoKeepsOriginalAndBoundsPreviewAndModelInput() throws Exception {
        var mapper = mock(ChatInputMapper.class);
        var objects = mock(ObjectStorage.class);
        var models = mock(ChatModels.class);
        when(mapper.publish(anyString())).thenReturn(1);
        when(models.list(false)).thenReturn(List.of(new ChatModels.Choice("default", "model", "provider", "v1",
                true, false, List.of(), "text", null, ChatFileType.Formats.enabled(true, false, false))));
        var files = new ChatFiles(mapper, catalog(),
                objects, mock(RedisChatQuota.class), models, settings());
        try {
            var bytes = new ByteArrayOutputStream();
            ImageIO.write(new BufferedImage(5712, 4284, BufferedImage.TYPE_INT_RGB), "jpeg", bytes);
            var original = bytes.toByteArray();
            assertThat(original.length).isLessThan(ChatInputs.IMAGE_LIMIT);
            var result = files.upload("owner", "IMG_7755.jpeg", "image/jpeg", new ByteArrayInputStream(original));
            assertThat(result.byteSize()).isEqualTo(original.length);
            var stored = ArgumentCaptor.forClass(byte[].class);
            var thumbnail = ArgumentCaptor.forClass(byte[].class);
            var file = ArgumentCaptor.forClass(Stored.class);
            verify(objects).write(file.capture(), stored.capture(), thumbnail.capture());
            assertThat(stored.getValue()).isEqualTo(original);
            var preview = ImageIO.read(new ByteArrayInputStream(thumbnail.getValue()));
            assertThat(preview.getWidth()).isEqualTo(640);
            assertThat(preview.getHeight()).isEqualTo(480);
            when(objects.read(file.getValue())).thenReturn(original);
            var model = ImageIO.read(new ByteArrayInputStream(files.read(file.getValue())));
            assertThat((long) model.getWidth() * model.getHeight()).isLessThanOrEqualTo(16_000_000);
            assertThat(model.getWidth()).isEqualTo(2856);
            assertThat(model.getHeight()).isEqualTo(2142);
            assertThat(original).isEqualTo(bytes.toByteArray());
        } finally {
            files.close();
        }
    }

    @Test
    void sourceDimensionsAreBoundedBeforeSubsampling() throws Exception {
        var processor = new ChatImageProcessor(1);
        for (int[] size : List.of(new int[] {32769, 1}, new int[] {1, 32769})) {
            var source = new BufferedImage(size[0], size[1], BufferedImage.TYPE_BYTE_GRAY);
            var bytes = new ByteArrayOutputStream();
            ImageIO.write(source, "png", bytes);
            for (Purpose purpose : Purpose.values()) {
                assertThatThrownBy(() -> processor.process(bytes.toByteArray(), "image/png", purpose))
                        .isInstanceOfSatisfying(ChatFailure.class,
                                ex -> assertThat(ex.error()).isEqualTo(ChatError.UNSUPPORTED_FILE));
            }
        }
        var boundary = new ByteArrayOutputStream();
        ImageIO.write(new BufferedImage(32768, 1, BufferedImage.TYPE_BYTE_GRAY), "png", boundary);
        var preview = processor.process(boundary.toByteArray(), "image/png", Purpose.UPLOAD_PREVIEW);
        assertThat(ImageIO.read(new ByteArrayInputStream(preview)).getWidth()).isEqualTo(640);
    }

    @Test
    void fortyEightMegapixelPortraitIsSubsampledBeforeDecoding() throws Exception {
        var images = new ChatImageProcessor(2);
        var bytes = new ByteArrayOutputStream();
        ImageIO.write(new BufferedImage(6048, 8064, BufferedImage.TYPE_BYTE_GRAY), "jpeg", bytes);
        var original = bytes.toByteArray();
        var preview = ImageIO.read(new ByteArrayInputStream(images.process(original, "image/jpeg", Purpose.UPLOAD_PREVIEW)));
        assertThat(preview.getWidth()).isEqualTo(480);
        assertThat(preview.getHeight()).isEqualTo(640);
        var model = ImageIO.read(new ByteArrayInputStream(images.process(original, "image/jpeg", Purpose.MODEL_INPUT)));
        assertThat(model.getWidth()).isEqualTo(3024);
        assertThat(model.getHeight()).isEqualTo(4032);
        assertThat(original).isEqualTo(bytes.toByteArray());
    }

    @Test
    void imageAboveSixtyFourMegapixelsIsAcceptedWithoutFullResolutionDecode() throws Exception {
        var images = new ChatImageProcessor(2);
        var bytes = new ByteArrayOutputStream();
        ImageIO.write(new BufferedImage(12000, 6000, BufferedImage.TYPE_BYTE_GRAY), "jpeg", bytes);
        var original = bytes.toByteArray();
        assertThat(original.length).isLessThan(ChatInputs.IMAGE_LIMIT);
        var preview = ImageIO.read(new ByteArrayInputStream(images.process(original, "image/jpeg", Purpose.UPLOAD_PREVIEW)));
        assertThat(preview.getWidth()).isEqualTo(640);
        assertThat(preview.getHeight()).isEqualTo(320);
        var model = ImageIO.read(new ByteArrayInputStream(images.process(original, "image/jpeg", Purpose.MODEL_INPUT)));
        assertThat(model.getWidth()).isEqualTo(4000);
        assertThat(model.getHeight()).isEqualTo(2000);
        assertThat(original).isEqualTo(bytes.toByteArray());
    }

    @Test
    void busyUploadDoesNotReadTheNextBodyAndFailureReleasesTheSlot() throws Exception {
        var models = mock(ChatModels.class);
        when(models.list(false)).thenReturn(List.of(new ChatModels.Choice("default", "model", "provider", "v1",
                false, true, List.of(), "text", null, ChatFileType.Formats.enabled(false, true, false))));
        var mapper = mock(ChatInputMapper.class);
        when(mapper.publish(anyString())).thenReturn(1);
        var files = new ChatFiles(mapper, catalog(),
                mock(ObjectStorage.class), mock(RedisChatQuota.class), models, settings());
        try {
            var next = new ByteArrayInputStream(new byte[] {65});
            var first = mock(java.io.InputStream.class);
            when(first.readNBytes(org.mockito.ArgumentMatchers.anyInt())).thenAnswer(invocation -> {
                assertThatThrownBy(() -> files.upload("other", "b.txt", "text/plain", next))
                        .isInstanceOfSatisfying(ChatFailure.class, ex -> assertThat(ex.error()).isEqualTo(ChatError.SYSTEM_BUSY));
                assertThat(next.available()).isOne();
                throw new java.io.IOException();
            });
            assertThatThrownBy(() -> files.upload("owner", "a.txt", "text/plain", first))
                    .isInstanceOfSatisfying(ChatFailure.class, ex -> assertThat(ex.error()).isEqualTo(ChatError.UNSUPPORTED_FILE));
            assertThat(files.upload("other", "b.txt", "text/plain", next).byteSize()).isOne();
        } finally {
            files.close();
        }
    }

    @Test
    void imageContentControlsUploadDespiteAnIncorrectClientMime() throws Exception {
        var mapper = mock(ChatInputMapper.class);
        var objects = mock(ObjectStorage.class);
        var models = mock(ChatModels.class);
        when(mapper.publish(anyString())).thenReturn(1);
        when(models.list(false)).thenReturn(List.of(new ChatModels.Choice("default", "model", "provider", "v1",
                true, false, List.of(), "text", null, ChatFileType.Formats.enabled(true, false, false))));
        var files = new ChatFiles(mapper, catalog(),
                objects, mock(RedisChatQuota.class), models, settings());
        try {
            var source = new ByteArrayOutputStream();
            ImageIO.write(new BufferedImage(48, 64, BufferedImage.TYPE_INT_RGB), "jpeg", source);
            for (var mime : List.of("image/jpeg", "image/heic", "image/heif")) {
                var result = files.upload("owner", "photo.jpeg", mime, new ByteArrayInputStream(source.toByteArray()));
                assertThat(result.mimeType()).isEqualTo("image/jpeg");
                assertThat(result.byteSize()).isEqualTo(source.size());
            }
            assertThatThrownBy(() -> files.upload("owner", "photo.jpeg", "image/jpeg",
                    new ByteArrayInputStream(new byte[] {1, 2, 3}))).isInstanceOf(ChatFailure.class);
            verify(objects, times(3)).write(any(Stored.class), any(byte[].class), any(byte[].class));
        } finally {
            files.close();
        }
    }

    @Test
    void jpegMimeAliasesStillRequireJpegContent() {
        for (var mime : List.of("image/jpeg", "image/jpg", "image/pjpeg", "IMAGE/JPEG; charset=binary")) {
            assertThat(ChatFileContent.acceptsMime(ChatFileType.JPEG, mime)).as(mime).isTrue();
        }
        assertThat(ChatFileContent.acceptsMime(ChatFileType.JPEG, "image/png")).isFalse();
        assertThat(ChatFileContent.acceptsMime(ChatFileType.PNG, "image/pjpeg")).isFalse();
        var images = new ChatImageProcessor(2);
        assertThatThrownBy(() -> images.process(new byte[] {1, 2, 3}, "image/jpeg", Purpose.UPLOAD_PREVIEW))
                .isInstanceOf(ChatFailure.class);
    }

    private static ChatCatalog catalog() {
        return new ChatCatalog(null, null, false, new ChatCatalog.Storage("chat", Duration.ofSeconds(5)));
    }

    private static S3Settings config(String endpoint, String domain) {
        return new S3Settings("chat-files", "us-east-1", URI.create(endpoint),
                URI.create(domain), "test-identity", "test-secret", false);
    }

    @Test
    void explicitlyConfiguredHttpOriginRetainsSignatureAndExpiry() {
        var storage = new S3Settings("chat-files", "us-east-1", URI.create("http://rustfs:9000"),
                URI.create("http://101.34.52.229:8088"), "test-identity", "test-secret", true);
        var objects = new S3ObjectStorage(storage, catalog());
        try {
            var access = objects.access(image(null), "preview");
            assertThat(access.url()).startsWith("http://101.34.52.229:8088/chat-files/chat/uploads/random.preview.png?");
            assertThat(access.url()).contains("X-Amz-Signature=", "X-Amz-Expires=300");
        } finally {
            objects.close();
        }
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
        var objects = new S3ObjectStorage(config(endpoint, "https://files.example.test"), catalog());
        try {
            var limit = LocalDateTime.now(ZoneOffset.UTC).plusSeconds(90);
            var access = objects.access(image(limit), "download");
            assertThat(access.url()).startsWith("https://files.example.test/chat-files/chat/uploads/random?")
                    .contains("X-Amz-Signature=", "response-content-disposition=", "%25E6%2588%25AA")
                    .doesNotContain("test-secret", "rustfs");
            assertThat(access.expiresAt()).isBeforeOrEqualTo(limit.toInstant(ZoneOffset.UTC));
            assertThatThrownBy(() -> objects.access(image(limit.minusMinutes(2)), "preview"))
                    .isInstanceOf(ChatFailure.class).hasMessage("NOT_FOUND");
            assertThatThrownBy(() -> objects.access(image(null), "unknown"))
                    .isInstanceOf(ChatFailure.class).hasMessage(ChatError.INVALID_INPUT.code());
        } finally {
            objects.close();
        }
    }

    @Test
    void failedDeleteDoesNotBlockTheRestOfTheExpiredBatch() {
        var mapper = mock(ChatInputMapper.class);
        var objects = mock(ObjectStorage.class);
        var first = image(LocalDateTime.now(ZoneOffset.UTC));
        var next = new Stored("next", "owner", null, "other", "test.txt", "text/plain", 10, "READY", first.expiresAt());
        when(mapper.expired()).thenReturn(List.of(first, next));
        when(mapper.markDeleting("id")).thenReturn(1);
        when(mapper.markDeleting("next")).thenReturn(1);
        doThrow(new IllegalStateException("test")).when(objects).delete(first);
        var files = new ChatFiles(mapper, null, objects, null, null, settings());
        try {
            files.cleanup();
            verify(mapper, never()).removed("id");
            verify(objects).delete(next);
            verify(mapper).removed("next");
        } finally {
            files.close();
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
        var catalog = catalog();
        var objects = new S3ObjectStorage(config("http://127.0.0.1:" + server.getAddress().getPort(),
                "https://files.example.test"), catalog);
        var mapper = mock(ChatInputMapper.class);
        var files = new ChatFiles(mapper, catalog, objects, null, null, settings());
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
    void failedPreviewWriteLeavesOnlyAnUnpublishedStagingRecord() throws Exception {
        var server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        var requests = new CopyOnWriteArrayList<String>();
        server.createContext("/", exchange -> {
            try (exchange) {
                exchange.getRequestBody().readAllBytes();
                var path = exchange.getRequestURI().getPath();
                requests.add(path);
                if ("DELETE".equals(exchange.getRequestMethod())) {
                    exchange.sendResponseHeaders(204, -1);
                } else {
                    exchange.sendResponseHeaders(path.endsWith(".preview.png") ? 503 : 200, -1);
                }
            }
        });
        server.start();
        var catalog = catalog();
        var mapper = mock(ChatInputMapper.class);
        var objects = new S3ObjectStorage(config("http://127.0.0.1:" + server.getAddress().getPort(),
                "https://files.example.test"), catalog);
        var files = new ChatFiles(mapper, catalog, objects, null, null, settings());
        try {
            var bytes = new ByteArrayOutputStream();
            ImageIO.write(new BufferedImage(8, 8, BufferedImage.TYPE_INT_RGB), "png", bytes);
            assertThatThrownBy(() -> files.stageGenerated("owner", bytes.toByteArray(), () -> {}))
                    .isInstanceOf(ChatFailure.class).hasMessage("SERVICE_UNAVAILABLE");
            var record = ArgumentCaptor.forClass(Stored.class);
            verify(mapper).stage(record.capture());
            verifyNoMoreInteractions(mapper);
            assertThat(record.getValue().sessionId()).isNull();
            String key = "/chat-files/chat/generated/" + record.getValue().id();
            assertThat(requests).containsExactly(key, key + ".preview.png");
            requests.clear();
            objects.delete(record.getValue());
            objects.delete(record.getValue());
            assertThat(requests).containsExactly(key + ".preview.png", key, key + ".preview.png", key);
        } finally {
            files.close();
            objects.close();
            server.stop(0);
        }
    }

    @Test
    void acceptedImagesShareTwoDecodersWithoutFailingOnABriefBurst() throws Exception {
        var bytes = new ByteArrayOutputStream();
        ImageIO.write(new BufferedImage(1200, 900, BufferedImage.TYPE_INT_RGB), "jpeg", bytes);
        byte[] image = bytes.toByteArray();
        var images = new ChatImageProcessor(2);
        var start = new CyclicBarrier(4);
        try (var pool = Executors.newFixedThreadPool(4)) {
            var results = new ArrayList<Future<byte[]>>();
            for (int i = 0; i < 4; i++) {
                results.add(pool.submit(() -> {
                    start.await(5, TimeUnit.SECONDS);
                    return images.process(image, "image/jpeg", Purpose.MODEL_INPUT);
                }));
            }
            for (var result : results) assertThat(result.get(5, TimeUnit.SECONDS)).isNotEmpty();
        }
    }

    @Test
    void jpegThatExpandsBeyondUploadLimitStillReachesModel() throws Exception {
        var source = new BufferedImage(3600, 3200, BufferedImage.TYPE_INT_RGB);
        var random = new Random(5);
        for (int y = 0; y < source.getHeight(); y++) {
            for (int x = 0; x < source.getWidth(); x++) source.setRGB(x, y, random.nextInt());
        }
        var bytes = new ByteArrayOutputStream();
        var writer = ImageIO.getImageWritersByFormatName("jpeg").next();
        try (var stream = ImageIO.createImageOutputStream(bytes)) {
            var params = writer.getDefaultWriteParam();
            params.setCompressionMode(ImageWriteParam.MODE_EXPLICIT);
            params.setCompressionQuality(.48f);
            writer.setOutput(stream);
            writer.write(null, new IIOImage(source, null, null), params);
        } finally {
            writer.dispose();
        }
        var images = new ChatImageProcessor(2);
        byte[] original = bytes.toByteArray();
        assertThat(original.length).isLessThanOrEqualTo(5 * 1024 * 1024);
        assertThat(images.process(original, "image/jpeg", Purpose.UPLOAD_PREVIEW)).isNotEmpty();
        byte[] input = images.process(original, "image/jpeg", Purpose.MODEL_INPUT);
        assertThat(input.length).isLessThanOrEqualTo(5 * 1024 * 1024);
        var decoded = ImageIO.read(new ByteArrayInputStream(input));
        assertThat(decoded.getWidth()).isLessThan(source.getWidth());
        assertThat(decoded.getHeight()).isCloseTo(decoded.getWidth() * 8 / 9, org.assertj.core.data.Offset.offset(1));
        assertThat(original).isEqualTo(bytes.toByteArray());
    }

    @Test
    void portraitPreviewPreservesAspectRatioAndTransparency() throws Exception {
        var images = new ChatImageProcessor(2);
        var bytes = new ByteArrayOutputStream();
        ImageIO.write(new BufferedImage(400, 800, BufferedImage.TYPE_INT_ARGB), "png", bytes);
        var preview = ImageIO.read(new ByteArrayInputStream(images.process(bytes.toByteArray(), "image/png", Purpose.UPLOAD_PREVIEW)));
        assertThat(preview.getWidth()).isEqualTo(320);
        assertThat(preview.getHeight()).isEqualTo(640);
        assertThat(preview.getColorModel().hasAlpha()).isTrue();
        var model = ImageIO.read(new ByteArrayInputStream(images.process(bytes.toByteArray(), "image/png", Purpose.MODEL_INPUT)));
        assertThat(model.getHeight()).isEqualTo(800);
        assertThat(model.getRGB(0, 0)).isZero();
        bytes.reset();
        ImageIO.write(new BufferedImage(1, 4000, BufferedImage.TYPE_INT_ARGB), "png", bytes);
        var narrow = ImageIO.read(new ByteArrayInputStream(images.process(bytes.toByteArray(), "image/png", Purpose.UPLOAD_PREVIEW)));
        assertThat(narrow.getWidth()).isOne();
        assertThat(narrow.getHeight()).isEqualTo(640);
    }
}
