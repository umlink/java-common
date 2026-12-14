package com.example.platform.admin;

import com.example.platform.admin.agent.dto.response.CreatedAgent;
import com.example.platform.agent.AgentModule;
import com.example.platform.architecture.ApplicationBoundaries;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.core.ResolvableType;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertThrows;

class ModuleBoundariesTest extends ApplicationBoundaries {
    ModuleBoundariesTest() {
        super(AdminApplication.class, "h5");
    }

    @Test
    void architectureChecksIncludeAgent() {
        assertThat(businessModules).contains(AgentModule.class);
    }

    @Test
    void collectionPayloadsCheckTheElementOwner() {
        var agents = ResolvableType.forClassWithGenerics(List.class, CreatedAgent.class);
        checkDto(agents, "com.example.platform.admin.agent.dto.response");
        assertThrows(AssertionError.class, () -> checkDto(agents, "com.example.platform.admin.other.dto.response"));
    }
}
