package com.example.platform.chat.service.run;

import com.example.platform.chat.domain.ChatInputs.Options;

/** Immutable submission shared by admission, duplicate detection and commit reconciliation. */
final class RunSubmission {
    final String owner;
    final String sessionId;
    final String key;
    final String hash;
    final Options options;
    final boolean starting;
    final String title;
    final String text;
    final String retryId;

    static RunSubmission start(String owner, String sessionId, String key, String text, String title, Options options) {
        return new RunSubmission(owner, sessionId, key, options, true, title, text, null);
    }

    static RunSubmission send(String owner, String sessionId, String key, String text, Options options) {
        return new RunSubmission(owner, sessionId, key, options, false, null, text, null);
    }

    static RunSubmission regenerate(String owner, String sessionId, String key, String retryId, Options options) {
        return new RunSubmission(owner, sessionId, key, options, false, null, null, retryId);
    }

    private RunSubmission(String owner, String sessionId, String key, Options options, boolean starting,
                          String title, String text, String retryId) {
        this.owner = owner;
        this.sessionId = sessionId;
        this.key = key;
        this.options = options;
        this.starting = starting;
        this.title = title;
        this.text = text;
        this.retryId = retryId;
        this.hash = options.digest(sessionId, text, retryId);
    }
}
