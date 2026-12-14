package com.example.platform.chat.service;

import com.example.platform.chat.config.ChatSettings;
import com.example.platform.chat.domain.ChatEvents.Reader;
import com.example.platform.chat.redis.RedisChatEventStore;
import com.example.platform.chat.redis.RedisChatQuota;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Service;

@Service
@Profile(ChatSettings.PROFILE)
public class ChatSubscriptions {
    // Allow readers and writers to release their shared slot after the last heartbeat.
    private static final long RELEASE_GRACE_MILLIS = 5000;
    private final RedisChatQuota quota;
    private final RedisChatEventStore events;

    public ChatSubscriptions(RedisChatQuota quota, RedisChatEventStore events) {
        this.quota = quota;
        this.events = events;
    }

    public void reserveSubscription(String owner, String slot, long ttlMillis) {
        quota.reserveSubscription(owner, slot, ttlMillis + RELEASE_GRACE_MILLIS);
    }

    public void releaseSubscription(String owner, String slot) {
        quota.releaseSubscription(owner, slot);
    }

    public Reader openStream(String run) {
        return events.openStream(run);
    }
}
