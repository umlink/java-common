package com.example.platform.chat.config;

import com.baomidou.mybatisplus.autoconfigure.ConfigurationCustomizer;
import com.baomidou.mybatisplus.autoconfigure.MybatisPlusPropertiesCustomizer;
import com.example.platform.chat.domain.ChatDeliveryMode;
import com.example.platform.chat.domain.ChatOutputType;
import com.example.platform.chat.domain.ChatRunStatus;
import com.example.platform.chat.mapper.ChatCodeTypeHandler;
import com.example.platform.chat.mapper.ChatMapper;
import java.util.Arrays;
import java.util.LinkedHashSet;
import org.mybatis.spring.annotation.MapperScan;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;

@Configuration(proxyBeanMethods = false)
@Profile(ChatSettings.PROFILE)
@EnableConfigurationProperties({ChatSettings.class, ChatCatalog.class, CompactionSettings.class})
@MapperScan(basePackageClasses = ChatMapper.class)
public class ChatConfiguration {
    @Bean
    ConfigurationCustomizer chatStatusCodes() {
        return configuration -> {
            var types = configuration.getTypeHandlerRegistry();
            types.register(ChatOutputType.class, new ChatCodeTypeHandler<>(ChatOutputType::code, ChatOutputType::fromCode));
            types.register(ChatRunStatus.class, new ChatCodeTypeHandler<>(ChatRunStatus::code, ChatRunStatus::fromCode));
            types.register(ChatDeliveryMode.class,
                    new ChatCodeTypeHandler<>(ChatDeliveryMode::code, ChatDeliveryMode::fromCode));
        };
    }

    @Bean
    MybatisPlusPropertiesCustomizer chatMapperLocations() {
        return properties -> {
            var locations = new LinkedHashSet<>(Arrays.asList(properties.getMapperLocations()));
            // Preserve the Agent or deployment override when both features are enabled.
            locations.add("classpath*:mybatis/chat/*.xml");
            properties.setMapperLocations(locations.toArray(String[]::new));
        };
    }
}
