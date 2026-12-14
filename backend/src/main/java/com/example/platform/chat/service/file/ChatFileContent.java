package com.example.platform.chat.service.file;

import com.example.platform.chat.domain.ChatError;
import com.example.platform.chat.domain.ChatFailure;
import com.example.platform.chat.domain.ChatFileType;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.HexFormat;
import java.util.Locale;
import java.util.zip.ZipInputStream;

final class ChatFileContent {
    private static final byte[] OLE_HEADER = HexFormat.of().parseHex("d0cf11e0a1b11ae1");
    private static final int ZIP_SCAN_LIMIT = 32 * 1024 * 1024;

    private ChatFileContent() {}

    static boolean acceptsMime(ChatFileType type, String declared) {
        if (declared == null || declared.isBlank()) return true;
        String mime = declared.split(";", 2)[0].strip().toLowerCase(Locale.ROOT);
        if (type.mime().equals(mime) || "application/octet-stream".equals(mime)) return true;
        // Source files are validated as UTF-8 and served as plain text, including HTML and scripts.
        if (type.kind() == ChatFileType.Kind.TEXT && mime.equals("text/plain")) return true;
        return switch (type) {
            case JPEG -> mime.equals("image/jpg") || mime.equals("image/pjpeg");
            case TEXT -> mime.startsWith("text/") || mime.startsWith("application/x-")
                    || mime.equals("application/javascript") || mime.equals("application/xml")
                    || mime.equals("application/yaml") || mime.equals("video/mp2t");
            case CSV -> mime.equals("application/vnd.ms-excel");
            case MARKDOWN -> mime.equals("text/x-markdown");
            case MOBI -> mime.equals("application/vnd.amazon.mobi8");
            default -> false;
        };
    }

    static void validateDocument(ChatFileType type, byte[] data) throws IOException {
        boolean valid = switch (type) {
            case PDF -> startsWith(data, 0, "%PDF-") && new String(data, Math.max(0, data.length - 1024),
                    Math.min(1024, data.length), StandardCharsets.ISO_8859_1).contains("%%EOF");
            case DOC -> officeStream(data, "WordDocument");
            case PPT -> officeStream(data, "PowerPoint Document");
            case XLS -> officeStream(data, "Workbook") || officeStream(data, "Book");
            case DOCX -> hasEntry(data, "word/document.xml");
            case PPTX -> hasEntry(data, "ppt/presentation.xml");
            case XLSX -> hasEntry(data, "xl/workbook.xml");
            case EPUB -> hasEntry(data, "META-INF/container.xml");
            case MOBI -> startsWith(data, 60, "BOOKMOBI");
            default -> false;
        };
        if (!valid) throw new ChatFailure(ChatError.UNSUPPORTED_FILE);
    }

    private static boolean startsWith(byte[] data, int offset, String marker) {
        return data.length >= offset + marker.length() && Arrays.equals(data, offset, offset + marker.length(),
                marker.getBytes(StandardCharsets.US_ASCII), 0, marker.length());
    }

    private static boolean officeStream(byte[] data, String name) {
        if (data.length < 512 || !Arrays.equals(data, 0, 8, OLE_HEADER, 0, 8)) return false;
        // Compound file directory entries are 128 bytes, starting with the UTF-16LE stream name.
        byte[] expected = (name + "\0").getBytes(StandardCharsets.UTF_16LE);
        for (int i = 512; i + 128 <= data.length; i += 128) {
            if (data[i + 66] == 2 && Arrays.equals(data, i, i + expected.length, expected, 0, expected.length)) {
                return true;
            }
        }
        return false;
    }

    private static boolean hasEntry(byte[] data, String name) throws IOException {
        // Bound decompression while locating the package marker. Never extract entries to disk.
        try (var zip = new ZipInputStream(new ByteArrayInputStream(data))) {
            byte[] buffer = new byte[8192];
            int remaining = ZIP_SCAN_LIMIT;
            for (int i = 0; i < 4096; i++) {
                var entry = zip.getNextEntry();
                if (entry == null) return false;
                if (name.equals(entry.getName())) return zip.read() >= 0;
                for (int read; (read = zip.read(buffer)) != -1; ) {
                    remaining -= read;
                    if (remaining < 0) return false;
                }
            }
            return false;
        } catch (IllegalArgumentException malformedName) {
            return false;
        }
    }
}
