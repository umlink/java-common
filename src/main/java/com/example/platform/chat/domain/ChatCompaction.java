package com.example.platform.chat.domain;

public final class ChatCompaction {
    private ChatCompaction() {}

    public record Summary(long version, long coveredQuestionSeq, String body, String provider) {}

    public record Request(String session, boolean automatic, String key, String hash) {}

    public record Receipt(String jobId, String requestHash) {}

    public record Status(String jobId, String status, String reason, Integer savedUnits, boolean automatic) {}

    public record Job(String id, Request request, ChatInputs.Selection model, long baseVersion, long targetSeq,
                      long timeoutMillis) {}
}
