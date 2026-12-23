package com.back.domain.ai.client;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.back.domain.ai.entity.AiCallType;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

/** 가짜 AI 가 내 컴퓨터 밖으로 나가지 않는지 확인한다. */
class AiClientProfileTest {

    private static final AiPrompt PROMPT = new AiPrompt(AiCallType.ANALYSIS, "지시문", "글", Object.class);

    @Test
    @DisplayName("local 에서는 가짜 AI 를 쓴다")
    void fakeInLocal() {
        runner("local")
                .run(context -> assertThat(context).getBean(AiClient.class).isInstanceOf(FakeAiClient.class));
    }

    @ParameterizedTest
    @ValueSource(strings = {"prod", "test"})
    @DisplayName("그 밖에서는 가짜 답을 주지 않고 실패한다")
    void disabledElsewhere(String profile) {
        runner(profile).run(context -> {
            AiClient client = context.getBean(AiClient.class);
            assertThatThrownBy(() -> client.ask(PROMPT))
                    .isInstanceOfSatisfying(
                            AiCallException.class,
                            e -> assertThat(e.getFailure()).isEqualTo(AiFailure.NOT_CONFIGURED));
        });
    }

    private ApplicationContextRunner runner(String profile) {
        return new ApplicationContextRunner()
                .withInitializer(context -> context.getEnvironment().setActiveProfiles(profile))
                .withUserConfiguration(FakeAiClient.class, DisabledAiClient.class);
    }
}
