package com.back.global.response;

import com.back.global.exception.BusinessException;
import com.back.global.exception.ErrorCode;
import com.fasterxml.jackson.annotation.JsonInclude;
import java.util.List;
import java.util.Map;

/**
 * 실패 응답의 공통 형식 (API 명세 0-4).
 *
 * <pre>
 * { "error": { "code": "...", "message": "...", "details": { ... }, "fieldErrors": [ ... ] } }
 * </pre>
 *
 * <p>{@code details}와 {@code fieldErrors}는 값이 있을 때만 나간다. 입력값 검증에 실패하면 {@code fieldErrors}에 칸마다 이유를
 * 넣는다.
 */
public record ErrorResponse(Body error) {

    public static ErrorResponse of(ErrorCode errorCode) {
        return of(errorCode, errorCode.getMessage());
    }

    public static ErrorResponse of(ErrorCode errorCode, String message) {
        return new ErrorResponse(new Body(errorCode.getCode(), message, Map.of(), List.of()));
    }

    public static ErrorResponse of(ErrorCode errorCode, List<FieldError> fieldErrors) {
        return new ErrorResponse(
                new Body(errorCode.getCode(), errorCode.getMessage(), Map.of(), List.copyOf(fieldErrors)));
    }

    public static ErrorResponse of(ErrorCode errorCode, String message, Map<String, ?> details) {
        return new ErrorResponse(new Body(errorCode.getCode(), message, BusinessException.copyOf(details), List.of()));
    }

    /**
     * {@code error} 안의 내용.
     *
     * @param code 프론트가 분기에 쓰는 값
     * @param message 화면에 바로 띄워도 되는 문구
     * @param details 에러마다 더 알려 줄 값. 예: 지울 수 없는 이유가 된 지원 ID
     * @param fieldErrors 입력값 검증에 실패한 칸들
     */
    @JsonInclude(JsonInclude.Include.NON_EMPTY)
    public record Body(String code, String message, Map<String, ?> details, List<FieldError> fieldErrors) {}

    /** 입력값 검증에 실패한 칸 하나. */
    public record FieldError(String field, String reason) {}
}
