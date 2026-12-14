package com.example.platform.agent.service.management;

import com.example.platform.agent.AgentModule;
import com.example.platform.agent.domain.AgentName;
import com.example.platform.agent.mapper.AgentMapper;
import java.util.UUID;
import java.util.regex.Pattern;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@Profile(AgentModule.PROFILE)
public class AgentCreationService {
    private static final Pattern IDEMPOTENCY_KEY = Pattern.compile("[a-zA-Z0-9._:-]{1,100}");
    private final AgentMapper agents;

    public AgentCreationService(AgentMapper agents) {
        this.agents = agents;
    }

    /**
     * Creates an Agent for the authenticated issuer and subject. Retrying the same key and
     * initial name returns the original ID for the lifetime of the Agent.
     *
     * @throws InvalidKey if the client key is outside the accepted format
     * @throws KeyReused if this creator already used the key with another initial name
     */
    @Transactional
    public String create(String issuer, String subject, String key, AgentName name) {
        if (key == null || !IDEMPOTENCY_KEY.matcher(key).matches()) {
            throw new InvalidKey();
        }
        // The unique key serializes competing creates. Compare the immutable creation name, even after a rename.
        agents.createOrKeep(UUID.randomUUID().toString(), issuer, subject, key, name.value());
        AgentMapper.Creation creation = agents.findCreation(issuer, subject, key);
        if (creation == null) {
            throw new IllegalStateException("Missing creation record after insert");
        }
        if (!creation.originalName().equals(name.value())) {
            throw new KeyReused();
        }
        return creation.id();
    }

    public static final class InvalidKey extends IllegalArgumentException {
        public InvalidKey() {
            super("Idempotency-Key 应为 1 至 100 个字母、数字、点、下划线、冒号或连字符");
        }
    }

    public static final class KeyReused extends RuntimeException {}
}
