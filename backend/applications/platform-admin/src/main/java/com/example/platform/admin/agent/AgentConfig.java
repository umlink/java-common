package com.example.platform.admin.agent;

import com.example.platform.agent.AgentModule;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Profile;

@Configuration(proxyBeanMethods = false)
@Profile(AgentModule.PROFILE)
@Import(AgentModule.class)
class AgentConfig {}
