package com.back.domain.ai.client;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.back.domain.ai.entity.AiCallType;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class DisabledAiClientTest {

    @Test
    @DisplayName("AI 서비스가 연결되기 전에는 가짜 답을 주지 않고 실패한다")
    void fails() {
        AiPrompt prompt = new AiPrompt(AiCallType.ANALYSIS, "지시문", "글");

        assertThatThrownBy(() -> new DisabledAiClient().ask(prompt))
                .isInstanceOfSatisfying(
                        AiCallException.class, e -> assertThat(e.getFailure()).isEqualTo(AiFailure.NOT_CONFIGURED));
    }
}
