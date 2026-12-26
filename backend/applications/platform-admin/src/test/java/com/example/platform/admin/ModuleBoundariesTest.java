package com.example.platform.admin;

import com.example.platform.architecture.ApplicationBoundaries;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.core.ResolvableType;

import static org.junit.jupiter.api.Assertions.assertThrows;

class ModuleBoundariesTest extends ApplicationBoundaries {
    ModuleBoundariesTest() {
        super(AdminApplication.class, "h5");
    }

    record SampleResponse(String id) {}

    @Test
    void collectionPayloadsCheckTheElementOwner() {
        var responses = ResolvableType.forClassWithGenerics(List.class, SampleResponse.class);
        checkDto(responses, "com.example.platform.admin");
        assertThrows(AssertionError.class, () -> checkDto(responses, "com.example.platform.admin.other.dto.response"));
    }
}
