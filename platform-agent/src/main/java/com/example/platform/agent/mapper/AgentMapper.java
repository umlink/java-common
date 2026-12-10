package com.example.platform.agent.mapper;

import com.example.platform.agent.AgentModule;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.springframework.context.annotation.Profile;

@Mapper
@Profile(AgentModule.PROFILE)
public interface AgentMapper {
    void createOrKeep(@Param("id") String id, @Param("issuer") String issuer, @Param("subject") String subject,
                      @Param("key") String key, @Param("name") String name);

    Creation findCreation(@Param("issuer") String issuer, @Param("subject") String subject, @Param("key") String key);

    record Creation(String id, String originalName) {}
}
