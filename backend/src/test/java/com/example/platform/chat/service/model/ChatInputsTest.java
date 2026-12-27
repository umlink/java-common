package com.example.platform.chat.service.model;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.example.platform.chat.config.ChatCatalog;
import com.example.platform.chat.config.ChatSettings;
import com.example.platform.chat.domain.ChatFailure;
import com.example.platform.chat.domain.ChatIdentity;
import com.example.platform.chat.domain.ChatInputs.Model;
import com.example.platform.chat.domain.ChatInputs.Options;
import com.example.platform.chat.domain.ChatInputs.Selection;
import com.example.platform.chat.domain.ChatInputs.Stored;
import com.example.platform.chat.domain.ChatOutputType;
import com.example.platform.chat.mapper.ChatInputMapper;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class ChatInputsTest {
    private static ChatSettings modelSettings() {
        var settings = mock(ChatSettings.class);
        when(settings.modelUrl()).thenReturn("https://example.com/chat/completions");
        when(settings.model()).thenReturn("flash");
        when(settings.systemPrompt()).thenReturn("");
        when(settings.contextTokens()).thenReturn(16384);
        when(settings.maxOutputTokens()).thenReturn(2048);
        return settings;
    }

    @Test
    void previewUsesCurrentModelButSendingRequiresItsVersionAndAnAvailableEffort() {
        var settings = modelSettings();
        var target = new ChatCatalog.Target(settings.modelUrl(), null, "custom", "A", List.of("low", "high"),
                false, false, false, false, 0, null, null, ChatOutputType.TEXT);
        var mapper = mock(ChatInputMapper.class);
        when(mapper.model("custom")).thenReturn(
                new Model("custom", "Custom", false, false, "low", true, ChatOutputType.TEXT));
        var models = new ChatModels(mapper, new ChatCatalog(Map.of("custom", target), "A", false, null), settings);

        var version = models.currentText("custom").selection().modelVersion();
        assertThatThrownBy(() -> models.resolve("custom", null, null)).hasMessage("MODEL_CHANGED");
        assertThatThrownBy(() -> models.resolve("custom", "outdated", "low")).hasMessage("MODEL_CHANGED");
        assertThatThrownBy(() -> models.resolve("custom", version, "high")).hasMessage("MODEL_CHANGED");
        var selected = models.resolve("custom", version, "low").selection();
        assertThat(selected.effort()).isEqualTo("low");
        when(mapper.model("custom")).thenReturn(
                new Model("custom", "Custom", false, false, "low", false, ChatOutputType.TEXT));
        assertThatThrownBy(() -> models.recheck(selected)).hasMessage("MODEL_CHANGED");

        assertThat(models.resolve("default", null, null)).isEqualTo(models.currentText(null));
        assertThatThrownBy(() -> models.resolve("default", null, "high")).hasMessage("MODEL_CHANGED");
    }

    @Test
    void legacyRetryUsesTheOriginalRecipientEvenWithoutAModelId() {
        var settings = modelSettings();
        var mapper = mock(ChatInputMapper.class);
        var models = new ChatModels(mapper, new ChatCatalog(null, "B", false, null), settings);
        var request = new Options(null, null, null, null, false);
        when(mapper.selection("old")).thenReturn(new Selection(null, null, "A", null, null, ChatOutputType.TEXT));
        assertThatThrownBy(() -> models.select("s", request, "old")).hasMessage("PROVIDER_BLOCKED");
        assertThatThrownBy(() -> models.forRun("old")).hasMessage("PROVIDER_BLOCKED");
        when(mapper.selection("old")).thenReturn(new Selection(null, null, null, null, null, ChatOutputType.TEXT));
        var allowed = new ChatModels(mapper, new ChatCatalog(null, "B", true, null), settings);
        assertThatThrownBy(() -> allowed.select("s", request, "old")).hasMessage("CONFIRM_PROVIDER");
        assertThat(allowed.select("s", new Options(null, null, null, null, true), "old").target().provider()).isEqualTo("B");
        when(mapper.selection("old")).thenReturn(new Selection(null, null, "B", null, null, ChatOutputType.TEXT));
        assertThat(models.select("s", request, "old").target().provider()).isEqualTo("B");
    }

    @Test
    void defaultModelRequiresBothConfiguredInputsAndPrivateStorage() {
        var settings = modelSettings();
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
        var image = new Stored("a", "owner", null, "key", "a.png", "image/png", 12, "READY", null);
        var text = new Stored("b", "owner", null, "key", "b.txt", "text/plain", 32, "READY", null);
        var budget = PromptBudget.inputBudget("系统说明", new ChatCatalog.Limits(16384, 2048), 4096);
        int free = budget.available() - budget.imageCost() - text.byteSize() - budget.textFileOverhead();
        var files = List.of(image, text);
        assertThat(PromptBudget.remaining(budget, "", files, "")).isEqualTo(free - budget.defaultPromptBytes());
        assertThat(PromptBudget.remaining(budget, "猫", files, "")).isEqualTo(free - 3);
        assertThat(PromptBudget.remaining(budget, "a".repeat(free), files, "")).isZero();
        assertThatThrownBy(() -> PromptBudget.remaining(budget, "a".repeat(free + 1), files, ""))
                .isInstanceOf(ChatFailure.class).hasMessage("CONTEXT_LIMIT");
    }

    @Test
    void modelLimitsUseTargetThenDeploymentThenProviderDefaults() {
        var settings = mock(ChatSettings.class);
        when(settings.contextTokens()).thenReturn(null);
        when(settings.maxOutputTokens()).thenReturn(null);
        var flash = new ChatCatalog.Target("https://api.deepseek.com/chat/completions", "", "deepseek-flash",
                "default", null, false, false, false, false, 0, null, null, ChatOutputType.TEXT);
        var small = new ChatCatalog.Target("https://example.org/chat/completions", "", "small",
                "other", null, false, false, false, true, 0, 4096, 512, ChatOutputType.TEXT);
        assertThat(flash.limits(settings).contextTokens()).isEqualTo(1_048_576);
        assertThat(flash.limits(settings).maxOutputTokens()).isNull();
        assertThat(PromptBudget.inputBudget("", flash.limits(settings), 0).available())
                .isEqualTo(1_048_576 - 131_072 - 24);
        when(settings.contextTokens()).thenReturn(32_768);
        when(settings.maxOutputTokens()).thenReturn(4096);
        assertThat(flash.limits(settings)).isEqualTo(new ChatCatalog.Limits(32_768, 4096));
        assertThat(small.limits(settings)).isEqualTo(new ChatCatalog.Limits(4096, 512));
        assertThatThrownBy(() -> new ChatCatalog.Limits(512, 512)).isInstanceOf(IllegalArgumentException.class);
        var budget = PromptBudget.inputBudget("", small.limits(settings), 0);
        assertThatThrownBy(() -> PromptBudget.remaining(budget, "问题", List.of(), "前".repeat(1200)))
                .isInstanceOf(ChatFailure.class).hasMessage("CONTEXT_LIMIT");
    }

    @Test
    void staleModelSelectionIsRejectedWhenOnlyTheEffectiveLimitsChange() {
        var settings = mock(ChatSettings.class);
        when(settings.modelUrl()).thenReturn("https://example.org/chat/completions");
        when(settings.model()).thenReturn("test");
        when(settings.systemPrompt()).thenReturn("");
        when(settings.contextTokens()).thenReturn(32_768);
        when(settings.maxOutputTokens()).thenReturn(null);
        var models = new ChatModels(mock(ChatInputMapper.class), new ChatCatalog(null, null, false, null), settings);
        var automatic = models.list(false).getFirst();
        when(settings.maxOutputTokens()).thenReturn(4096);
        var explicit = models.list(false).getFirst();
        assertThatThrownBy(() -> models.resolve("default", automatic.modelVersion(), null))
                .isInstanceOf(ChatFailure.class).hasMessage("MODEL_CHANGED");
        when(settings.contextTokens()).thenReturn(16_384);
        assertThatThrownBy(() -> models.resolve("default", explicit.modelVersion(), null))
                .isInstanceOf(ChatFailure.class).hasMessage("MODEL_CHANGED");
    }

    @Test
    void reservesBudgetForTheWholeCurrentTurnBeforeAcceptance() {
        var budget = PromptBudget.inputBudget("", new ChatCatalog.Limits(16384, 4096), 4096);
        var image = new Stored("id", "owner", null, "key", "a.png", "image/png", 65536, "READY", null);
        var text = new Stored("id", "owner", null, "key", "b.txt", "text/plain", 65536, "READY", null);
        assertThat(PromptBudget.remaining(budget, "", List.of(image), "")).isPositive();
        assertThatThrownBy(() -> PromptBudget.remaining(budget, "", List.of(text), ""))
                .isInstanceOf(ChatFailure.class).hasMessage("CONTEXT_LIMIT");
    }
}
