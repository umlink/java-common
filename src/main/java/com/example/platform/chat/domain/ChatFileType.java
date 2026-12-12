package com.example.platform.chat.domain;

import java.util.Arrays;
import java.util.List;
import java.util.Locale;

/** The picker and the server use the same extension lists. */
public enum ChatFileType {
    JPEG(Kind.IMAGE, "image/jpeg", "jpg", "jpeg"),
    PNG(Kind.IMAGE, "image/png", "png"),
    GIF(Kind.IMAGE, "image/gif", "gif"),
    WEBP(Kind.IMAGE, "image/webp", "webp"),
    MARKDOWN(Kind.TEXT, "text/markdown", "md", "markdown"),
    CSV(Kind.TEXT, "text/csv", "csv"),
    JSON(Kind.TEXT, "application/json", "json"),
    TEXT(Kind.TEXT, "text/plain", "txt", "tsv", "jsonl", "xml", "yaml", "yml", "toml", "ini",
            "properties", "log", "sql", "java", "kt", "kts", "scala", "go", "rs", "py", "rb", "php",
            "js", "jsx", "mjs", "cjs", "ts", "tsx", "vue", "html", "htm", "css", "scss", "less",
            "c", "h", "cc", "cpp", "hpp", "cs", "swift", "dart", "sh", "bash", "zsh", "ps1"),
    PDF(Kind.DOCUMENT, "application/pdf", "pdf"),
    DOC(Kind.DOCUMENT, "application/msword", "doc"),
    DOCX(Kind.DOCUMENT, "application/vnd.openxmlformats-officedocument.wordprocessingml.document", "docx"),
    PPT(Kind.DOCUMENT, "application/vnd.ms-powerpoint", "ppt"),
    PPTX(Kind.DOCUMENT, "application/vnd.openxmlformats-officedocument.presentationml.presentation", "pptx"),
    XLS(Kind.DOCUMENT, "application/vnd.ms-excel", "xls"),
    XLSX(Kind.DOCUMENT, "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet", "xlsx"),
    EPUB(Kind.DOCUMENT, "application/epub+zip", "epub"),
    MOBI(Kind.DOCUMENT, "application/x-mobipocket-ebook", "mobi");

    public enum Kind { IMAGE, TEXT, DOCUMENT }

    private final Kind kind;
    private final String mime;
    private final List<String> extensions;

    ChatFileType(Kind kind, String mime, String... extensions) {
        this.kind = kind;
        this.mime = mime;
        this.extensions = List.of(extensions);
    }

    public Kind kind() { return kind; }
    public String mime() { return mime; }
    public String extension() { return extensions.getFirst(); }

    public static ChatFileType of(String name) {
        int dot = name.lastIndexOf('.');
        if (dot >= 0) {
            String extension = name.substring(dot + 1).toLowerCase(Locale.ROOT);
            for (var type : values()) {
                if (type.extensions.contains(extension)) return type;
            }
        }
        throw new ChatFailure(ChatError.UNSUPPORTED_FILE);
    }

    private static List<String> extensions(Kind kind) {
        return Arrays.stream(values()).filter(t -> t.kind == kind).flatMap(t -> t.extensions.stream()).toList();
    }

    private static final List<String> IMAGES = extensions(Kind.IMAGE);
    private static final List<String> TEXTS = extensions(Kind.TEXT);
    private static final List<String> DOCUMENTS = extensions(Kind.DOCUMENT);

    public record Formats(List<String> images, List<String> text, List<String> documents) {
        public static Formats enabled(boolean images, boolean text, boolean documents) {
            return new Formats(images ? IMAGES : List.of(), text ? TEXTS : List.of(), documents ? DOCUMENTS : List.of());
        }

        public boolean supports(ChatFileType type) {
            return switch (type.kind) {
                case IMAGE -> !images.isEmpty();
                case TEXT -> !text.isEmpty();
                case DOCUMENT -> !documents.isEmpty();
            };
        }
    }
}
