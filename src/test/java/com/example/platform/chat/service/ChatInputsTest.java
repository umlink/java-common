package com.example.platform.chat.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.example.platform.chat.config.ChatCatalog;
import com.example.platform.chat.config.ChatSettings;
import com.example.platform.chat.domain.ChatFailure;
import com.example.platform.chat.domain.ChatIdentity;
import com.example.platform.chat.domain.ChatInputs.Options;
import com.example.platform.chat.domain.ChatInputs.Stored;
import com.example.platform.chat.domain.ChatOutputType;
import com.example.platform.chat.mapper.ChatInputMapper;
import java.util.List;
import org.junit.jupiter.api.Test;

class ChatInputsTest {
    @Test
    void defaultModelRequiresBothConfiguredInputsAndPrivateStorage() {
        var settings = mock(ChatSettings.class);
        when(settings.modelUrl()).thenReturn("https://example.com/chat/completions");
        when(settings.model()).thenReturn("flash");
        when(settings.systemPrompt()).thenReturn("");
        when(settings.contextTokens()).thenReturn(16384);
        var mapper = mock(ChatInputMapper.class);
        var catalog = new ChatCatalog(null, null, false, mock(ChatCatalog.Storage.class));
        var original = new ChatModels(mapper, catalog, settings).list(false).getFirst();
        assertThat(original.supportsMultimodal()).isFalse();
        assertThat(original.textFiles()).isFalse();

        when(settings.modelImageBudget()).thenReturn(1024);
        when(settings.modelTextFiles()).thenReturn(true);
        var models = new ChatModels(mapper, catalog, settings);
        var choice = models.list(false).getFirst();
        assertThat(choice.supportsMultimodal()).isTrue();
        assertThat(choice.textFiles()).isTrue();
        assertThat(choice.inputBudget().imageCost()).isEqualTo(1024);
        assertThat(models.resolve("default", choice.modelVersion(), null).choice()).isEqualTo(choice);
        assertThatThrownBy(() -> models.resolve("default", original.modelVersion(), null))
                .isInstanceOf(ChatFailure.class).hasMessage("MODEL_CHANGED");

        var offline = new ChatModels(mapper, new ChatCatalog(null, null, false, null), settings);
        var disabled = offline.resolve(null, null, null).choice();
        assertThat(disabled.supportsMultimodal()).isFalse();
        assertThat(disabled.textFiles()).isFalse();
        assertThat(disabled.inputBudget()).isNull();
    }

    @Test
    void keepsLegacyDigestButDistinguishesOrderAndConsent() {
        var legacy = new Options(null, null, null, null, false);
        assertThat(legacy.digest("s", "hello", null)).isEqualTo(ChatIdentity.digest("send", "s", "hello"));
        var ids = List.of(ChatIdentity.id(), ChatIdentity.id());
        String digest = new Options("vision", "v", "high", ids, false).digest("s", "hello", null);
        assertThat(digest)
                .isNotEqualTo(new Options("vision", "v", "high", ids.reversed(), false).digest("s", "hello", null))
                .isNotEqualTo(new Options("vision", "v", "high", ids, true).digest("s", "hello", null));
    }

    @Test
    void imageKeysAreDistinctAndCannotCarryFileInputsOrEffort() {
        var text = new Options("studio", "v", null, null, false);
        var image = new Options("studio", "v", null, null, false, ChatOutputType.IMAGE);
        assertThat(text.digest("s", "one", null)).isNotEqualTo(image.digest("s", "one", null));
        assertThat(image.digest("s", null, "run")).isNotEqualTo(text.digest("s", null, "run"));
        assertThatThrownBy(() -> new Options("studio", "v", "low", null, false, ChatOutputType.IMAGE))
                .isInstanceOf(ChatFailure.class);
        assertThatThrownBy(() -> new Options("studio", "v", null, List.of(ChatIdentity.id()), false, ChatOutputType.IMAGE))
                .isInstanceOf(ChatFailure.class);
        assertThatThrownBy(() -> ChatOutputType.requested("other")).isInstanceOf(ChatFailure.class);
    }

    @Test
    void rejectsAmbiguousOrMalformedOptions() {
        String id = ChatIdentity.id();
        assertThatThrownBy(() -> new Options(null, null, null, List.of(id, id), false))
                .isInstanceOf(ChatFailure.class);
        assertThatThrownBy(() -> new Options(null, null, null, List.of("file"), false))
                .isInstanceOf(ChatFailure.class);
        assertThatThrownBy(() -> new Options("vision", null, "high", null, false))
                .isInstanceOf(ChatFailure.class);
        assertThatThrownBy(() -> new Options(null, null, "high", null, false))
                .isInstanceOf(ChatFailure.class);
    }

    @Test
    void advertisedBudgetMatchesTheServerForMixedAttachmentsAndUtf8Prompts() {
        var settings = mock(ChatSettings.class);
        when(settings.contextTokens()).thenReturn(16384);
        when(settings.maxOutputTokens()).thenReturn(2048);
        when(settings.systemPrompt()).thenReturn("系统说明");
        var image = new Stored("a", "owner", null, "key", "a.png", "image/png", 12, "READY", null);
        var text = new Stored("b", "owner", null, "key", "b.txt", "text/plain", 32, "READY", null);
        var budget = ChatContextService.inputBudget(settings, 4096);
        int free = budget.available() - budget.imageCost() - text.byteSize() - budget.textFileOverhead();
        var files = List.of(image, text);
        assertThat(ChatContextService.remaining(settings, "", files, 4096)).isEqualTo(free - budget.defaultPromptBytes());
        assertThat(ChatContextService.remaining(settings, "猫", files, 4096)).isEqualTo(free - 3);
        assertThat(ChatContextService.remaining(settings, "a".repeat(free), files, 4096)).isZero();
        assertThatThrownBy(() -> ChatContextService.remaining(settings, "a".repeat(free + 1), files, 4096))
                .isInstanceOf(ChatFailure.class).hasMessage("CONTEXT_LIMIT");
    }

    @Test
    void reservesBudgetForTheWholeCurrentTurnBeforeAcceptance() {
        var settings = mock(ChatSettings.class);
        when(settings.contextTokens()).thenReturn(16384);
        when(settings.maxOutputTokens()).thenReturn(4096);
        when(settings.systemPrompt()).thenReturn("");
        var image = new Stored("id", "owner", null, "key", "a.png", "image/png", 65536, "READY", null);
        var text = new Stored("id", "owner", null, "key", "b.txt", "text/plain", 65536, "READY", null);
        assertThat(ChatContextService.remaining(settings, "", List.of(image), 4096)).isPositive();
        assertThatThrownBy(() -> ChatContextService.remaining(settings, "", List.of(text), 4096))
                .isInstanceOf(ChatFailure.class).hasMessage("CONTEXT_LIMIT");
    }
}
