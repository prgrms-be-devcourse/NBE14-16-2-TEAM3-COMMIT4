package com.back.domain.ai.config;

import static org.assertj.core.api.Assertions.assertThat;

import com.back.domain.ai.client.AiFailure;
import com.back.domain.ai.entity.AiCallType;
import io.micrometer.core.instrument.Meter;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class AiMeterConfigTest {

    private final SimpleMeterRegistry registry = new SimpleMeterRegistry();

    @Test
    @DisplayName("설정한 모델 이름과 none 은 그대로 두고, 처음 보는 이름은 other 로 묶는다")
    void groupsModelNames() {
        registry.config().meterFilter(AiMeterConfig.modelTagFilter("configured-model"));

        assertThat(modelTag("ai.call.duration", "configured-model")).isEqualTo("configured-model");
        assertThat(modelTag("ai.call.duration", "none")).isEqualTo("none");
        assertThat(modelTag("ai.call.duration", "configured-model-20270101-abc123"))
                .isEqualTo("other");
        assertThat(modelTag("ai.call.tokens.input", "surprise")).isEqualTo("other");
    }

    @Test
    @DisplayName("설정한 모델이 없으면 이름은 모두 other 이고, AI 호출이 아닌 숫자는 건드리지 않는다")
    void noConfiguredModel() {
        registry.config().meterFilter(AiMeterConfig.modelTagFilter(""));

        assertThat(modelTag("ai.call.duration", "anything")).isEqualTo("other");
        assertThat(modelTag("some.other.meter", "anything")).isEqualTo("anything");
    }

    @Test
    @DisplayName("설정이 비었으면 빈 모델 이름도 빈 채로 두지 않고 other 로 묶는다")
    void blankModelNames() {
        registry.config().meterFilter(AiMeterConfig.modelTagFilter(""));

        assertThat(modelTag("ai.call.duration", "")).isEqualTo("other");
        assertThat(modelTag("ai.call.tokens.input", "  ")).isEqualTo("other");
    }

    @Test
    @DisplayName("켜자마자 종류, 결과, 이유, 모델 갈래마다 호출 수와 토큰 수가 0 으로 있다")
    void startsAtZero() {
        AiMeterConfig.zeroMeters("configured-model").bindTo(registry);

        for (AiCallType type : AiCallType.values()) {
            for (String model : new String[] {"configured-model", "other", "none"}) {
                String[] success = {"type", type.name(), "result", "success", "reason", "none", "model", model};
                assertThat(registry.get("ai.call.duration")
                                .tags(success)
                                .timer()
                                .count())
                        .isZero();
                for (AiFailure failure : AiFailure.values()) {
                    String[] failed = {
                        "type", type.name(), "result", "failure", "reason", failure.name(), "model", model
                    };
                    assertThat(registry.get("ai.call.duration")
                                    .tags(failed)
                                    .timer()
                                    .count())
                            .isZero();
                    assertThat(registry.get("ai.call.tokens.input")
                                    .tags(failed)
                                    .counter()
                                    .count())
                            .isZero();
                    assertThat(registry.get("ai.call.tokens.output")
                                    .tags(failed)
                                    .counter()
                                    .count())
                            .isZero();
                }
            }
        }
    }

    private String modelTag(String name, String model) {
        Meter meter = registry.counter(name, "model", model);
        return meter.getId().getTag("model");
    }
}
