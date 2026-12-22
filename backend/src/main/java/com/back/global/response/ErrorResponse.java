package com.back.global.response;

import com.back.global.exception.ErrorCode;
import com.fasterxml.jackson.annotation.JsonInclude;
import java.util.List;

/**
 * 실패 응답의 공통 형식.
 *
 * <p>필드는 노션 API 명세서를 확인하기 전의 임시안이다.
 */
@JsonInclude(JsonInclude.Include.NON_EMPTY)
public record ErrorResponse(boolean success, String code, String message, List<FieldError> errors) {

    public static ErrorResponse of(ErrorCode errorCode) {
        return new ErrorResponse(false, errorCode.getCode(), errorCode.getMessage(), List.of());
    }

    public static ErrorResponse of(ErrorCode errorCode, String message) {
        return new ErrorResponse(false, errorCode.getCode(), message, List.of());
    }

    public static ErrorResponse of(ErrorCode errorCode, List<FieldError> errors) {
        return new ErrorResponse(false, errorCode.getCode(), errorCode.getMessage(), errors);
    }

    /** 입력값 검증에 실패한 필드 하나. */
    public record FieldError(String field, String reason) {}
}
