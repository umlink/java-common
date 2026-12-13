package com.example.platform.chat.config;

import static org.assertj.core.api.Assertions.assertThat;

import com.example.platform.PlatformApplication;
import com.example.platform.agent.mapper.AgentMapper;
import com.example.platform.chat.mapper.ChatMapper;
import com.example.platform.chat.service.ChatRunService;
import com.example.platform.h5.controller.ChatController;
import org.apache.ibatis.session.SqlSessionFactory;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.ConfigDataApplicationContextInitializer;
import org.springframework.boot.test.context.runner.WebApplicationContextRunner;

class ChatAssemblyTest {
    private final WebApplicationContextRunner app = new WebApplicationContextRunner()
            .withInitializer(new ConfigDataApplicationContextInitializer())
            .withUserConfiguration(PlatformApplication.class);
    private static final String CHAT = ChatMapper.class.getName() + ".view";
    private static final String AGENT = AgentMapper.class.getName() + ".createOrKeep";

    @Test
    void defaultAndMysqlOnlyDoNotLoadChatOrAgentSql() {
        app.run(context -> assertThat(context).hasNotFailed().doesNotHaveBean(ChatController.class)
                .doesNotHaveBean(ChatRunService.class).doesNotHaveBean(ChatMapper.class));
        app.withPropertyValues("spring.profiles.active=mysql", "spring.datasource.url=jdbc:mysql://127.0.0.1:1/test")
                .run(context -> {
                    assertThat(context).hasNotFailed().doesNotHaveBean(ChatController.class);
                    var configuration = context.getBean(SqlSessionFactory.class).getConfiguration();
                    assertThat(configuration.hasStatement(CHAT)).isFalse();
                    assertThat(configuration.hasStatement(AGENT)).isFalse();
                });
    }

    @Test
    void chatAndAgentCanAssembleTheirSeparateMappersTogether() {
        enabled("chat").run(context -> {
            var settings = context.getBean(ChatSettings.class);
            assertThat(settings.pendingSlots()).isEqualTo(settings.generationSlots());
            assertThat(settings.queueSeconds()).isEqualTo(30);
            assertThat(context).hasNotFailed().hasSingleBean(ChatController.class).hasSingleBean(ChatMapper.class);
            var configuration = context.getBean(SqlSessionFactory.class).getConfiguration();
            assertThat(configuration.hasStatement(CHAT)).isTrue();
            assertThat(configuration.hasStatement(AGENT)).isFalse();
        });
        enabled("agent,chat").withPropertyValues("chat.generation-slots=7", "agent.security.issuer=https://issuer.example.test",
                "agent.security.audience=agent-api", "agent.security.jwk-set-uri=https://issuer.example.test/jwks")
                .run(context -> {
                    assertThat(context).hasNotFailed().hasSingleBean(ChatMapper.class).hasSingleBean(AgentMapper.class);
                    assertThat(context.getBean(ChatSettings.class).pendingSlots()).isEqualTo(7);
                    var configuration = context.getBean(SqlSessionFactory.class).getConfiguration();
                    assertThat(configuration.hasStatement(CHAT)).isTrue();
                    assertThat(configuration.hasStatement(AGENT)).isTrue();
                });
    }

    private WebApplicationContextRunner enabled(String profiles) {
        return app.withPropertyValues("spring.profiles.active=" + profiles,
                "spring.datasource.url=jdbc:mysql://127.0.0.1:1/test", "spring.flyway.enabled=false",
                "spring.data.redis.host=127.0.0.1", "spring.data.redis.port=1",
                "chat.redis-namespace=test-chat", "chat.model-url=http://127.0.0.1:1/v1/chat/completions",
                "chat.model=test", "chat.api-key=", "chat.security.issuer=https://issuer.example.test",
                "chat.security.audience=chat-api", "chat.security.jwk-set-uri=https://issuer.example.test/jwks");
    }
}
