package com.example.platform.modules.agentdemo;

import com.example.platform.modules.agentdemo.mapper.AgentMapper;
import com.example.platform.modules.agentdemo.service.AgentCreationService;
import org.mybatis.spring.annotation.MapperScan;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.FullyQualifiedAnnotationBeanNameGenerator;
import org.springframework.context.annotation.Profile;

/** Application entry point for Agent use cases and persistence. */
@Configuration(proxyBeanMethods = false)
@Profile(AgentDemoModule.PROFILE)
@MapperScan(basePackageClasses = AgentMapper.class, nameGenerator = FullyQualifiedAnnotationBeanNameGenerator.class)
public final class AgentDemoModule {
    public static final String PROFILE = "agent";

    @Bean
    AgentCreationService agentDemoCreationService(AgentMapper agents) {
        return new AgentCreationService(agents);
    }
}
