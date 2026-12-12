package com.example.platform.admin.dto.request;

import com.example.platform.agent.domain.AgentName;
import io.swagger.v3.oas.annotations.media.Schema;
import tools.jackson.core.JsonParser;
import tools.jackson.core.JsonToken;
import tools.jackson.databind.DeserializationContext;
import tools.jackson.databind.ValueDeserializer;
import tools.jackson.databind.annotation.JsonDeserialize;

public record CreateAgentRequest(
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED,
                description = "去除首尾空白后须有 1 至 " + AgentName.MAX_CODE_POINTS
                        + " 个 Unicode 码点，且不得包含控制字符或未配对的代理码元")
        @JsonDeserialize(using = NameDeserializer.class)
        String name) {

    // Reject scalar coercion at the HTTP boundary. AgentName owns the rules for the string itself.
    static final class NameDeserializer extends ValueDeserializer<String> {
        @Override
        public String deserialize(JsonParser parser, DeserializationContext context) {
            if (!parser.hasToken(JsonToken.VALUE_STRING)) {
                return context.reportInputMismatch(String.class, "name must be a JSON string");
            }
            return parser.getString();
        }
    }
}
