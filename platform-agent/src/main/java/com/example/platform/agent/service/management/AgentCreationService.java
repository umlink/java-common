package com.example.platform.agent.service.management;

import com.example.platform.agent.domain.AgentName;
import com.example.platform.agent.domain.CreationKey;
import com.example.platform.agent.mapper.AgentMapper;
import java.util.UUID;
import org.springframework.transaction.annotation.Transactional;

public class AgentCreationService {
    private final AgentMapper agents;

    public AgentCreationService(AgentMapper agents) {
        this.agents = agents;
    }

    /**
     * Creates an Agent for the authenticated issuer and subject. Retrying the same key and
     * initial name returns the original ID for the lifetime of the Agent.
     *
     * @throws KeyReused if this creator already used the key with another initial name
     */
    @Transactional
    public String create(String issuer, String subject, CreationKey key, AgentName name) {
        // The unique key serializes competing creates. Compare the immutable creation name, even after a rename.
        agents.createOrKeep(UUID.randomUUID().toString(), issuer, subject, key.value(), name.value());
        AgentMapper.Creation creation = agents.findCreation(issuer, subject, key.value());
        if (creation == null) {
            throw new IllegalStateException("Missing creation record after insert");
        }
        if (!creation.originalName().equals(name.value())) {
            throw new KeyReused();
        }
        return creation.id();
    }

    public static final class KeyReused extends RuntimeException {}
}
