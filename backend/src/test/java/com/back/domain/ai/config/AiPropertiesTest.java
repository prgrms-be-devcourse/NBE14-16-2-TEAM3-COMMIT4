package com.back.domain.ai.config;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.back.domain.ai.entity.AiCallType;
import com.back.support.IntegrationTest;
import java.time.Duration;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

@IntegrationTest
class AiPropertiesTest {

    private static final Duration TIMEOUT = Duration.ofSeconds(1);

    @Autowired
    private AiProperties properties;

    @Test
    @DisplayName("설정 파일의 횟수와 하루 전체 상한 20번을 읽는다")
    void bindsApplicationYml() {
        assertThat(properties.dailyLimits()).isEqualTo(Map.of(AiCallType.BASE_REVIEW, 3, AiCallType.ANALYSIS, 5));
        assertThat(properties.dailyCallCap()).isEqualTo(20);
    }

    @Test
    @DisplayName("한도를 빠뜨리거나 잘못 적으면 서버가 켜지지 않는다")
    void rejectsWrongValues() {
        Map<AiCallType, Integer> limits = Map.of(AiCallType.BASE_REVIEW, 3, AiCallType.ANALYSIS, 5);

        assertRejected(Map.of(AiCallType.ANALYSIS, 5), null, TIMEOUT);
        assertRejected(
                Map.of(AiCallType.BASE_REVIEW, 3, AiCallType.ANALYSIS, 5, AiCallType.REQUIREMENT, 1), null, TIMEOUT);
        assertRejected(Map.of(AiCallType.BASE_REVIEW, -1, AiCallType.ANALYSIS, 5), null, TIMEOUT);
        assertRejected(limits, -1, TIMEOUT);
        assertRejected(limits, null, null);
        assertRejected(limits, null, Duration.ZERO);
    }

    private static void assertRejected(Map<AiCallType, Integer> limits, Integer cap, Duration timeout) {
        assertThatThrownBy(() -> new AiProperties(limits, cap, timeout, true))
                .isInstanceOf(IllegalArgumentException.class);
    }
}
