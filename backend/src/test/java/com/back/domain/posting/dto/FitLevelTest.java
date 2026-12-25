package com.back.domain.posting.dto;

import static com.back.domain.posting.dto.PostingSummaryResponse.FitLevel.HIGH;
import static com.back.domain.posting.dto.PostingSummaryResponse.FitLevel.LOW;
import static com.back.domain.posting.dto.PostingSummaryResponse.FitLevel.MEDIUM;
import static org.assertj.core.api.Assertions.assertThat;

import com.back.domain.posting.dto.PostingSummaryResponse.FitLevel;
import java.math.BigDecimal;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class FitLevelTest {

    private static FitLevel of(String total, int recommendScore) {
        return FitLevel.of(new BigDecimal(total), recommendScore);
    }

    @Test
    @DisplayName("LOW 와 그 위의 경계는 추천 기준 점수 설정을 따른다")
    void followsRecommendScore() {
        assertThat(of("59.99", 60)).isEqualTo(LOW);
        assertThat(of("60", 60)).isEqualTo(MEDIUM);
        assertThat(of("65", 70)).isEqualTo(LOW);
        assertThat(of("70", 70)).isEqualTo(MEDIUM);
        assertThat(of("50", 50)).isEqualTo(MEDIUM);
    }

    @Test
    @DisplayName("HIGH 는 80점 이상이고, 추천 기준이 80보다 높으면 그 기준 이상이다")
    void high() {
        assertThat(of("80", 60)).isEqualTo(HIGH);
        assertThat(of("85", 90)).isEqualTo(LOW);
        assertThat(of("90", 90)).isEqualTo(HIGH);
    }
}
