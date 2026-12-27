package com.example.platform.h5.stream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.hamcrest.Matchers.startsWith;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.timeout;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.example.platform.chat.config.ChatSettings;
import com.example.platform.chat.domain.ChatDeliveryMode;
import com.example.platform.chat.domain.ChatError;
import com.example.platform.chat.domain.ChatEvents;
import com.example.platform.chat.domain.ChatFailure;
import com.example.platform.chat.domain.ChatIdentity;
import com.example.platform.chat.domain.ChatRunStatus;
import com.example.platform.chat.domain.ChatState.StreamState;
import com.example.platform.chat.service.ChatSubscriptions;
import com.example.platform.chat.service.model.ChatModels;
import com.example.platform.chat.service.run.ChatRunService;
import com.example.platform.framework.security.BearerErrorHandler;
import com.example.platform.framework.web.advice.ApiExceptionAdvice;
import com.example.platform.framework.web.filter.TraceResponseFilter;
import com.example.platform.h5.advice.H5ChatExceptionHandler;
import com.example.platform.h5.controller.chat.H5ChatRunController;
import io.micrometer.tracing.Tracer;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.support.StaticListableBeanFactory;
import org.springframework.http.MediaType;
import org.springframework.security.authentication.CredentialsExpiredException;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.security.web.access.ExceptionTranslationFilter;
import org.springframework.security.web.method.annotation.AuthenticationPrincipalArgumentResolver;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import tools.jackson.databind.ObjectMapper;

class ChatStreamContractTest {
    @Test
    void browserCursorIsDecimalAndNotTheRedisId() {
        assertThat(ChatStream.cursor(null)).isZero();
        assertThat(ChatStream.cursor("11")).isEqualTo(11);
        assertThatThrownBy(() -> ChatStream.cursor("11-0")).isInstanceOf(ChatFailure.class);
        assertThatThrownBy(() -> ChatStream.cursor("-1")).isInstanceOf(ChatFailure.class);
        assertThatThrownBy(() -> ChatStream.cursor("9223372036854775808")).isInstanceOf(ChatFailure.class);
    }

    @Nested
    class Admission {
        private final String owner = ChatIdentity.owner("https://issuer.test", "user");
        private final ChatRunService runs = mock(ChatRunService.class);
        private final ChatSubscriptions subscriptions = mock(ChatSubscriptions.class);
        private final ChatSettings settings = mock(ChatSettings.class);
        private ChatStream stream;
        private MockMvc mvc;

        @BeforeEach
        void setUp() {
            when(settings.subscribers()).thenReturn(1);
            when(settings.streamTimeout()).thenReturn(Duration.ofMillis(20));
            when(runs.streamState(owner, "r", 0)).thenReturn(
                    new StreamState("r", ChatRunStatus.RUNNING, ChatDeliveryMode.STREAM, null));
            stream = new ChatStream(runs, subscriptions, settings);
            mvc = MockMvcBuilders.standaloneSetup(new H5ChatRunController(runs, stream, mock(ChatModels.class)))
                    .setControllerAdvice(new H5ChatExceptionHandler(), new ApiExceptionAdvice())
                    .setCustomArgumentResolvers(new AuthenticationPrincipalArgumentResolver())
                    .addFilters(new TraceResponseFilter(new StaticListableBeanFactory().getBeanProvider(Tracer.class)),
                            new ExceptionTranslationFilter(new BearerErrorHandler(new ObjectMapper())))
                    .build();
        }

        @AfterEach
        void tearDown() {
            SecurityContextHolder.clearContext();
            stream.shutdown();
        }

        private ResultActions subscribe(Instant expiry, String cursor) throws Exception {
            // The token passed the filter before the admission checks began.
            var jwt = Jwt.withTokenValue("fixture").header("alg", "RS256")
                    .issuer("https://issuer.test").subject("user").expiresAt(expiry).build();
            SecurityContextHolder.getContext().setAuthentication(new JwtAuthenticationToken(jwt, List.of()));
            return mvc.perform(get("/api/chat/h5/runs/r/events").accept(MediaType.TEXT_EVENT_STREAM)
                    .header("Last-Event-ID", cursor))
                    .andExpect(header().exists("X-Trace-Id"))
                    .andExpect(result -> jsonPath("$.traceId").value(result.getResponse().getHeader("X-Trace-Id")).match(result));
        }

        @Test
        void expiredTokenAfterStateReadChallengesWithoutReserving() throws Exception {
            subscribe(Instant.now().minusSeconds(1), "0")
                    .andExpect(status().isUnauthorized())
                    .andExpect(header().string("WWW-Authenticate", startsWith("Bearer")))
                    .andExpect(jsonPath("$.code").value("UNAUTHENTICATED"));
            verify(runs).streamState(owner, "r", 0);
            verifyNoInteractions(subscriptions);
        }

        @Test
        void invalidCursorRemainsAClientError() throws Exception {
            subscribe(Instant.now().plusSeconds(60), "1-0")
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));
            verifyNoInteractions(runs, subscriptions);
        }

        @Test
        void admissionCannotExtendTheStreamDeadline() throws Exception {
            delayReservationBeyondDeadline();
            subscribe(Instant.now().plusSeconds(60), "0")
                    .andExpect(status().isServiceUnavailable())
                    .andExpect(jsonPath("$.code").value("SERVICE_UNAVAILABLE"))
                    .andExpect(result -> assertThat(result.getResolvedException()).isInstanceOfSatisfying(
                            ChatFailure.class, error -> assertThat(error.error()).isEqualTo(ChatError.DEPENDENCY_UNAVAILABLE)));
            verifyReleased();
        }

        @Test
        void tokenExpiryDuringReservationReleasesTheSlot() {
            when(settings.streamTimeout()).thenReturn(Duration.ofSeconds(5));
            delayReservationBeyondDeadline();
            assertThatThrownBy(() -> stream.subscribe(owner, "r", Instant.now().plusMillis(250), "0", () -> true))
                    .isInstanceOf(CredentialsExpiredException.class);
            verifyReleased();
        }

        private void delayReservationBeyondDeadline() {
            doAnswer(invocation -> {
                Thread.sleep(invocation.getArgument(2, Long.class) + 10);
                return null;
            }).when(subscriptions).reserveSubscription(eq(owner), anyString(), anyLong());
        }

        private void verifyReleased() {
            var slot = ArgumentCaptor.forClass(String.class);
            verify(subscriptions).reserveSubscription(eq(owner), slot.capture(), anyLong());
            verify(subscriptions).releaseSubscription(owner, slot.getValue());
            verify(subscriptions, never()).openStream(anyString());
        }
    }

    @Test
    void redisGapClosesReaderAndFreesTheOnlySubscriptionSlot() {
        var settings = mock(ChatSettings.class);
        when(settings.subscribers()).thenReturn(1);
        when(settings.streamTimeout()).thenReturn(Duration.ofSeconds(30));
        var runs = mock(ChatRunService.class);
        when(runs.streamState("owner", "r", 0)).thenReturn(
                new StreamState("r", ChatRunStatus.RUNNING, ChatDeliveryMode.STREAM, null));
        var subscriptions = mock(ChatSubscriptions.class);
        var first = mock(ChatEvents.Reader.class);
        var second = mock(ChatEvents.Reader.class);
        when(subscriptions.openStream("r")).thenReturn(first, second);
        var gap = List.of(new ChatEvents.Event(2, "delta", "gap"));
        when(first.read(0)).thenReturn(gap);
        when(second.read(0)).thenReturn(gap);
        var stream = new ChatStream(runs, subscriptions, settings);
        try {
            stream.subscribe("owner", "r", Instant.now().plusSeconds(60), null, () -> true);
            verify(subscriptions, timeout(3000)).releaseSubscription(eq("owner"), anyString());
            verify(first).close();
            stream.subscribe("owner", "r", Instant.now().plusSeconds(60), null, () -> true);
            verify(subscriptions, timeout(3000).times(2)).releaseSubscription(eq("owner"), anyString());
            verify(second).close();
        } finally {
            stream.shutdown();
        }
    }

    @Test
    void terminalEventDoesNotEmitAnIdOrAnAdditionalTextBatch() {
        var view = new StreamState("r1", ChatRunStatus.CANCELLED, ChatDeliveryMode.SNAPSHOT_ONLY,
                "USER_CANCELLED");
        var pieces = ChatStream.terminal(view).build();
        assertThat(pieces).anyMatch(p -> p.getData() instanceof ChatStream.Terminal);
        assertThat(pieces).noneMatch(p -> p.getData() instanceof String value && value.contains("id:"));
        assertThat(pieces).noneMatch(p -> p.getData() instanceof ChatStream.Delta);
    }
}
