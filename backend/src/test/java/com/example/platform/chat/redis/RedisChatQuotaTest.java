package com.example.platform.chat.redis;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.example.platform.chat.config.ChatSettings;
import com.example.platform.chat.domain.ChatError;
import com.example.platform.chat.domain.ChatFailure;
import java.time.Duration;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.dao.QueryTimeoutException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;

@ExtendWith(MockitoExtension.class)
class RedisChatQuotaTest {
    private static final String ACCOUNT = "it:chat:v13:account:{owner}:";
    @Mock private StringRedisTemplate redis;
    @Mock private ValueOperations<String, String> values;
    @Mock private ChatSettings settings;
    private RedisChatQuota quota;

    @BeforeEach
    void setup() {
        when(settings.redisNamespace()).thenReturn("it");
        quota = new RedisChatQuota(redis, settings);
    }

    @Test
    void lostReservationReplyReleasesOnlyTheUnusedCandidateAndItsRate() {
        when(redis.opsForValue()).thenReturn(values);
        when(values.get(anyString())).thenReturn("OPEN");
        when(settings.generationTimeout()).thenReturn(Duration.ofSeconds(120));
        when(redis.execute(any(), anyList(), anyString(), anyString(), anyString(), anyString()))
                .thenThrow(new QueryTimeoutException("lost reply"));
        unavailable(() -> quota.reserveRun("owner", "run"));
        unavailable(() -> quota.reserveCompaction("owner", "job", 30000));
        verify(redis).execute(any(), eq(List.of(ACCOUNT + "generation", ACCOUNT + "rate")), eq("run"), eq("true"));
        verify(redis).execute(any(), eq(List.of(ACCOUNT + "compaction", ACCOUNT + "compaction-rate")), eq("job"), eq("true"));
    }

    @Test
    void subscriptionCleanupHasNoRateKeyAndItsFailureKeepsTheServiceError() {
        when(redis.execute(any(), anyList(), any(Object[].class))).thenThrow(new QueryTimeoutException("offline"));
        unavailable(() -> quota.reserveSubscription("owner", "slot", 150000));
        verify(redis).execute(any(), eq(List.of(ACCOUNT + "subscription")), eq("slot"), eq("false"));
    }

    @Test
    void failedGateReadDoesNotAttemptReservationOrCleanup() {
        when(redis.opsForValue()).thenReturn(values);
        when(values.get(anyString())).thenThrow(new QueryTimeoutException("offline"));
        unavailable(() -> quota.reserveCompaction("owner", "job", 30000));
        verify(redis, never()).execute(any(), anyList(), any(Object[].class));
    }

    @Test
    void explicitLimitDoesNotTriggerCleanup() {
        when(redis.execute(any(), anyList(), any(Object[].class))).thenReturn(0L);
        assertThatThrownBy(() -> quota.reserveSubscription("owner", "slot", 150000))
                .isInstanceOfSatisfying(ChatFailure.class, e -> assertThat(e.error()).isEqualTo(ChatError.TOO_MANY_REQUESTS));
        verify(redis).execute(any(), anyList(), any(Object[].class));
    }

    @Test
    void uploadAttemptsRemainCountedWhenTheReplyIsLost() {
        when(redis.execute(any(), anyList(), any(Object[].class))).thenThrow(new QueryTimeoutException("lost reply"));
        unavailable(() -> quota.limitUploads("owner"));
        verify(redis).execute(any(), anyList(), any(Object[].class));
    }

    private static void unavailable(Runnable request) {
        assertThatThrownBy(request::run)
                .isInstanceOfSatisfying(ChatFailure.class, e -> assertThat(e.error()).isEqualTo(ChatError.DEPENDENCY_UNAVAILABLE));
    }
}
