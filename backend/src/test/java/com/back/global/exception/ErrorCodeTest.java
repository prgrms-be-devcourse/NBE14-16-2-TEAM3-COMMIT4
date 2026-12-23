package com.back.global.exception;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.http.HttpStatusCode;

class ErrorCodeTest {

    @ParameterizedTest(name = "{0} -> {1}")
    @CsvSource({
        "400, INVALID_INPUT",
        "401, LOGIN_REQUIRED",
        "403, FORBIDDEN",
        "404, NOT_FOUND",
        "405, METHOD_NOT_ALLOWED",
        "406, NOT_ACCEPTABLE",
        "409, INVALID_INPUT",
        "413, PAYLOAD_TOO_LARGE",
        "415, UNSUPPORTED_MEDIA_TYPE",
        "429, INVALID_INPUT",
        "500, INTERNAL_ERROR",
        "503, INTERNAL_ERROR"
    })
    @DisplayName("상태 코드로는 공통 코드만 고른다. 도메인 코드는 나오지 않는다")
    void fromStatus(int status, ErrorCode expected) {
        assertThat(ErrorCode.fromStatus(HttpStatusCode.valueOf(status))).isEqualTo(expected);
    }
}
