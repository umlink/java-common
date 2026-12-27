package com.example.platform.chat.service.run;

import com.example.platform.chat.config.ChatSettings;
import com.example.platform.chat.domain.ChatState.Lease;
import java.time.Duration;
import java.util.concurrent.CancellationException;
import java.util.concurrent.atomic.AtomicBoolean;

/** Local monotonic deadlines start when the database request was sent, before any network delay. */
final class GenerationLease {
    private static final long SAFE_MARGIN = Duration.ofMillis(250).toNanos();
    final long began;
    final long deadline;
    private final AtomicBoolean renewing = new AtomicBoolean();
    private volatile boolean stopped;
    private volatile long validUntil;
    private volatile long nextRenew;

    GenerationLease(long began, Lease lease) {
        this.began = began;
        deadline = began + Duration.between(lease.now(), lease.deadlineAt()).toNanos();
        confirm(began, lease);
    }

    boolean valid() {
        return !stopped && System.nanoTime() < validUntil;
    }

    void check() {
        if (!valid()) throw new CancellationException();
    }

    void stop() {
        stopped = true;
    }

    boolean beginRenewal(long now) {
        return valid() && now >= nextRenew && renewing.compareAndSet(false, true);
    }

    void endRenewal() {
        renewing.set(false);
    }

    void confirm(long sent, Lease lease) {
        validUntil = sent + Duration.between(lease.now(), lease.leaseUntil()).toNanos() - SAFE_MARGIN;
        nextRenew = sent + Duration.ofSeconds(ChatSettings.RENEW_SECONDS).toNanos();
    }

    void deferRenewal(long sent) {
        nextRenew = sent + Duration.ofSeconds(1).toNanos();
    }
}
