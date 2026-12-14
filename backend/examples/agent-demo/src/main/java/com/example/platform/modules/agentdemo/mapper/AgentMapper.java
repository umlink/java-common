package com.example.platform.modules.agentdemo.mapper;

import org.apache.ibatis.annotations.Param;

public interface AgentMapper {
    void createOrKeep(@Param("id") String id, @Param("issuer") String issuer, @Param("subject") String subject,
                      @Param("key") String key, @Param("name") String name);

    Creation findCreation(@Param("issuer") String issuer, @Param("subject") String subject, @Param("key") String key);

    record Creation(String id, String originalName) {}
}
