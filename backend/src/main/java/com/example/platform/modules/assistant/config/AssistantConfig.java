package com.example.platform.modules.assistant.config;

import com.example.platform.modules.assistant.tool.QueryTools;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Map;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.chat.client.advisor.ToolCallingAdvisor;
import org.springframework.ai.model.tool.ToolCallLimitBehavior;
import org.springframework.ai.model.tool.ToolCallingManager;
import org.springframework.ai.openai.OpenAiChatModel;
import org.springframework.ai.openai.OpenAiChatOptions;
import org.springframework.ai.tool.execution.DefaultToolExecutionExceptionProcessor;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;
import org.springframework.core.io.ClassPathResource;
import org.springframework.util.Assert;

@Configuration(proxyBeanMethods = false)
@Profile("procurement")
class AssistantConfig {
    @Bean
    @ConditionalOnProperty(name = "procurement.ai.enabled", havingValue = "true")
    ChatClient procurementAssistant(QueryTools tools,
            @Value("${procurement.ai.base-url}") String baseUrl,
            @Value("${procurement.ai.model}") String model,
            @Value("${procurement.ai.api-key}") String apiKey,
            @Value("${procurement.ai.max-tools}") int maxTools,
            @Value("${procurement.ai.disable-thinking}") boolean disableThinking,
            @Value("${procurement.ai.timeout}") Duration timeout) throws IOException {
        Assert.hasText(baseUrl, "Configure procurement.ai.base-url");
        Assert.hasText(model, "Configure procurement.ai.model");
        Assert.hasText(apiKey, "Configure procurement.ai.api-key");
        var options = OpenAiChatOptions.builder().model(model).baseUrl(baseUrl).apiKey(apiKey)
                .timeout(timeout).maxRetries(0).streamUsage(true).replayReasoningContent(true);
        if (disableThinking) {
            options.extraBody(Map.of("thinking", Map.of("type", "disabled")));
        }
        var chatModel = OpenAiChatModel.builder().options(options.build()).build();
        var calls = ToolCallingManager.builder()
                .maxTotalToolCalls(maxTools).onLimitExceeded(ToolCallLimitBehavior.THROW)
                .resolutionFallbackEnabled(false)
                .toolExecutionExceptionProcessor(new DefaultToolExecutionExceptionProcessor(true))
                .build();
        String system = new ClassPathResource("assistant/system.txt").getContentAsString(StandardCharsets.UTF_8);
        String ui = new ClassPathResource("assistant/openui.txt").getContentAsString(StandardCharsets.UTF_8);
        return ChatClient.builder(chatModel).defaultSystem(system + "\n" + ui).defaultTools(tools)
                .defaultAdvisors(ToolCallingAdvisor.builder().toolCallingManager(calls).build())
                .build();
    }
}
