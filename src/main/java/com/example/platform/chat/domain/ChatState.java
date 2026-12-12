package com.example.platform.chat.domain;

import java.time.LocalDateTime;
import java.util.List;

public final class ChatState {
    private ChatState() {}

    public record Session(String id, String ownerId, String title, LocalDateTime createdAt,
                          LocalDateTime updatedAt, String activeRunId, long nextMessageSeq) {}

    public record Run(String id, String sessionId, String userMessageId, String assistantMessageId,
                      String clientRequestId, String requestHash, ChatRunStatus status,
                      String ownerInstanceId, LocalDateTime pendingDeadlineAt, LocalDateTime leaseUntil,
                      LocalDateTime deadlineAt, long snapshotSeq, ChatDeliveryMode deliveryMode,
                      String errorCode, ChatOutputType outputType) {
        public boolean mayWrite(String instance, LocalDateTime now) {
            return status == ChatRunStatus.RUNNING && instance.equals(ownerInstanceId)
                    && leaseUntil.isAfter(now) && deadlineAt.isAfter(now);
        }

        public boolean expired(LocalDateTime now) {
            return switch (status) {
                case PENDING -> !pendingDeadlineAt.isAfter(now);
                case RUNNING -> !leaseUntil.isAfter(now) || !deadlineAt.isAfter(now);
                default -> false;
            };
        }
    }

    public record View(String runId, String assistantMessageId, ChatRunStatus status,
                       ChatDeliveryMode deliveryMode, String text, long snapshotSeq, String errorCode,
                       String modelId, String modelName, String provider, String effort, ChatOutputType outputType,
                       String fileId, String fileName, String mimeType, Integer byteSize) {
        public List<ChatInputs.FileInfo> attachments() {
            return fileId == null ? List.of() : List.of(new ChatInputs.FileInfo(fileId, fileName, mimeType, byteSize));
        }
    }

    public record Message(String id, long messageSeq, String role, String body, LocalDateTime createdAt,
                          String runId, ChatRunStatus status, Long snapshotSeq, String attachmentIds,
                          String modelId, String modelName, String provider, String effort, ChatOutputType outputType) {}

    public record ActiveRun(String runId, String assistantMessageId, ChatRunStatus status) {}

    public record History(List<Message> messages, Long nextBeforeMessageSeq, ActiveRun activeRun,
                          java.util.Map<String, ChatInputs.FileInfo> files) {}

    public record SessionItem(String id, String title, LocalDateTime createdAt, LocalDateTime updatedAt) {}

    public record SessionPage(List<SessionItem> sessions, LocalDateTime nextBeforeUpdatedAt,
                              String nextBeforeId) {}

    public record Accepted(String runId, ChatRunStatus status, String userMessageId,
                           String assistantMessageId, boolean replayed) {}

    public record Snapshot(long seq, String text) {}

    public record Turn(String question, String answer, boolean withFiles) {}

    public record Input(String role, Object content) {}

    public record Lease(LocalDateTime now, LocalDateTime leaseUntil, LocalDateTime deadlineAt) {}

    public record Finalized(String runId, ChatRunStatus status, ChatDeliveryMode deliveryMode,
                            String errorCode, boolean changed) {}
}
