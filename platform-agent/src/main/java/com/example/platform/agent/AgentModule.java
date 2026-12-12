package com.example.platform.agent;

import com.example.platform.agent.mapper.AgentMapper;
import com.example.platform.agent.service.management.AgentCreationService;
import org.mybatis.spring.annotation.MapperScan;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;

/** Application entry point for Agent use cases and persistence. */
@Configuration(proxyBeanMethods = false)
@Profile(AgentModule.PROFILE)
@MapperScan(basePackageClasses = AgentMapper.class)
public final class AgentModule {
    public static final String PROFILE = "agent";

    @Bean
    AgentCreationService agentCreationService(AgentMapper agents) {
        return new AgentCreationService(agents);
    }
}
