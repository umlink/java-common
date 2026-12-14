package com.example.platform.agent.config;

import com.example.platform.agent.AgentModule;
import com.example.platform.agent.mapper.AgentMapper;
import org.mybatis.spring.annotation.MapperScan;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;

@Configuration(proxyBeanMethods = false)
@Profile(AgentModule.PROFILE)
@MapperScan(basePackageClasses = AgentMapper.class)
class AgentPersistenceConfig {}
