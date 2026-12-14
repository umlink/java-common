package com.example.platform.chat.provider.openai;

import static org.assertj.core.api.Assertions.assertThat;

import com.example.platform.chat.config.ChatCatalog;
import com.example.platform.chat.domain.ChatError;
import java.nio.charset.StandardCharsets;
import java.util.List;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

class OpenAiImageModelTest {
    @Test
    void onlyAcceptsOneBoundedInlineImage() {
        var model = new OpenAiImageModel(JsonMapper.builder().build(), new ChatCatalog(null, null, false, null));
        try {
            for (String invalid : List.of("{}", "not json", "{\"data\":[{\"url\":\"https://example.invalid/image\"}]}",
                    "{\"data\":[{\"b64_json\":\"%%%%\"}]}", "{\"data\":[{\"b64_json\":\"AQ==\"},{}]}",
                    "{\"data\":[{\"b64_json\":\"" + "A".repeat(7_000_000) + "\"}]}")) {
                var result = model.decode(invalid.getBytes(StandardCharsets.UTF_8), 200, "test");
                assertThat(result.error()).isEqualTo(ChatError.MODEL_ERROR);
                assertThat(result.bytes()).isNull();
            }
            assertThat(model.decode("{\"data\":[{\"b64_json\":\"AQ==\"}]}".getBytes(StandardCharsets.UTF_8),
                    200, "test").bytes()).containsExactly(1);
        } finally {
            model.close();
        }
    }
}
