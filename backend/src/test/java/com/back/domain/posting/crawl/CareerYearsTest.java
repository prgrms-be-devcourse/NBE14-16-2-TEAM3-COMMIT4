package com.back.domain.posting.crawl;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;

class CareerYearsTest {

    @ParameterizedTest
    @CsvSource(
            value = {"신입|0|0", "3년 이상|3|null", "경력 3년 이상|3|null", "5년 이하|0|5", "3~5년|3|5", "경력 3년 ~ 5년|3|5", "3-5년|3|5"
            },
            delimiter = '|',
            nullValues = "null")
    @DisplayName("분명한 표현은 연차 구간으로 읽는다")
    void clear(String text, Integer min, Integer max) {
        assertThat(CareerYears.parse(text)).isEqualTo(new CareerYears(min, max));
    }

    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(strings = {"경력 무관", "협의", "경력", "신입/경력", "신입 또는 3년 이상", "3년 이상 우대", "5~3년", "99년 이상"})
    @DisplayName("애매하거나 잘못된 표현은 비운다")
    void unclear(String text) {
        assertThat(CareerYears.parse(text)).isEqualTo(new CareerYears(null, null));
    }
}
