package com.example.platform.chat.provider.openai;

import static org.assertj.core.api.Assertions.assertThat;

import com.example.platform.chat.domain.ChatError;
import com.example.platform.chat.domain.ChatIdentity;
import com.example.platform.chat.domain.ChatRunStatus;
import com.example.platform.chat.domain.ChatState.Usage;
import java.io.BufferedReader;
import java.io.IOException;
import java.io.StringReader;
import org.junit.jupiter.api.Test;

class ChatProtocolTest {
    @Test
    void framesAcceptLineEndVariantsAndDiscardAnIncompleteTail() throws Exception {
        var reader = new BufferedReader(new StringReader(
                ": heartbeat\r\ndata: 总价\r\ndata: 不是\r\n\r\ndata: 100 元\n\ndata: 不完整\n"));
        assertThat(OpenAiChatModel.readFrame(reader)).isEqualTo("总价\n不是");
        assertThat(OpenAiChatModel.readFrame(reader)).isEqualTo("100 元");
        assertThat(OpenAiChatModel.readFrame(reader)).isNull();
        var cr = new BufferedReader(new StringReader("data: 文本\r\r")) {
            @Override
            public int read() throws IOException {
                int ch = super.read();
                if (ch == -1) throw new AssertionError("Reading past the blank CR would block an open stream");
                return ch;
            }
        };
        assertThat(OpenAiChatModel.readFrame(cr)).isEqualTo("文本");
    }

    @Test
    void eofAloneIsNotSuccessAndTruncationIsNotACompletedReply() {
        assertThat(OpenAiChatModel.result("stop", null, null, null).status()).isEqualTo(ChatRunStatus.COMPLETED);
        assertThat(OpenAiChatModel.result(null, null, null, null).error()).isEqualTo(ChatError.STREAM_BROKEN);
        assertThat(OpenAiChatModel.result("length", new Usage(null, null, 12), "p1", null).status()).isEqualTo(ChatRunStatus.INTERRUPTED);
        assertThat(OpenAiChatModel.result("max_tokens", null, null, null).error()).isEqualTo(ChatError.OUTPUT_LIMIT);
        assertThat(OpenAiChatModel.result("content_filter", null, null, null).error()).isEqualTo(ChatError.MODEL_REFUSED);
        assertThat(OpenAiChatModel.result("unrecognized", null, null, null).error()).isEqualTo(ChatError.UNKNOWN_FINISH);
    }

    @Test
    void ownershipUsesBothClaimBoundariesAndNeverConflatesDelimiters() {
        assertThat(ChatIdentity.owner("ab", "c")).isNotEqualTo(ChatIdentity.owner("a", "bc"));
        assertThat(ChatIdentity.owner("abc", "1")).isNotEqualTo(ChatIdentity.owner("def", "1"));
        assertThat(ChatIdentity.validId(ChatIdentity.id())).isTrue();
    }
}
