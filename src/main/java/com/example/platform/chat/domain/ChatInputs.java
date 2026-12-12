package com.example.platform.chat.domain;

import java.time.LocalDateTime;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;

public final class ChatInputs {
    private ChatInputs() {}

    public record Options(String modelId, String modelVersion, String reasoningEffort,
                          List<String> attachmentIds, boolean allowProviderChange, ChatOutputType outputType,
                          boolean continuation) {
        public Options(String modelId, String modelVersion, String effort, List<String> ids, boolean allowChange,
                       ChatOutputType outputType) {
            this(modelId, modelVersion, effort, ids, allowChange, outputType, false);
        }

        public Options(String modelId, String modelVersion, String effort, List<String> ids, boolean allowChange) {
            this(modelId, modelVersion, effort, ids, allowChange, ChatOutputType.TEXT);
        }

        public Options {
            attachmentIds = attachmentIds == null ? List.of() : attachmentIds;
            if (outputType == ChatOutputType.IMAGE && (!attachmentIds.isEmpty() || reasoningEffort != null)) {
                throw new ChatFailure(ChatError.INVALID_INPUT);
            }
            if (attachmentIds.size() > 4 || attachmentIds.stream().anyMatch(id -> !ChatIdentity.validId(id))
                    || new HashSet<>(attachmentIds).size() != attachmentIds.size()
                    || (reasoningEffort != null && !reasoningEffort.matches("[a-z]{1,16}"))
                    || (modelId == null && (reasoningEffort != null || !continuation && modelVersion != null))
                    || (modelId != null && (modelVersion == null || !modelId.matches("[a-z0-9_-]{1,64}")))) {
                throw new ChatFailure(ChatError.INVALID_INPUT);
            }
            attachmentIds = List.copyOf(attachmentIds);
        }

        public String digest(String session, String text, String retry) {
            String operation = retry == null ? "send" : "regenerate";
            if (continuation) operation = "continue";
            if (outputType == ChatOutputType.IMAGE) operation = "image-" + operation;
            String payload = retry == null ? text : retry;
            if (modelId == null && modelVersion == null && attachmentIds.isEmpty() && !allowProviderChange) {
                return ChatIdentity.digest(operation, session, payload);
            }
            return ChatIdentity.digest(operation, session, payload, Objects.toString(modelId, ""),
                    Objects.toString(modelVersion, ""), Objects.toString(reasoningEffort, ""),
                    String.join(",", attachmentIds), Boolean.toString(allowProviderChange));
        }
    }

    public record Model(String id, String displayName, boolean images, boolean textFiles, String efforts,
                        boolean enabled, ChatOutputType outputType) {}
    public record Selection(String modelId, String modelName, String provider, String modelVersion, String effort,
                            ChatOutputType outputType) {}
    public record FileInfo(String id, String fileName, String mimeType, int byteSize) {}
    public record Stored(String id, String ownerId, String sessionId, String objectKey, String fileName,
                         String mimeType, int byteSize, String state, LocalDateTime expiresAt) {
        public FileInfo info() { return new FileInfo(id, fileName, mimeType, byteSize); }
    }

    public static List<String> ids(String values) {
        return values == null || values.isEmpty() ? List.of() : List.of(values.split(","));
    }
}
