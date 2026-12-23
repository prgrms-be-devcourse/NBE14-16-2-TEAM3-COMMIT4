package com.back.global.exception;

import java.util.Map;
import lombok.Getter;

/** 서비스 규칙을 어겼을 때 던지는 예외. {@link GlobalExceptionHandler}가 에러 응답으로 바꾼다. */
@Getter
public class BusinessException extends RuntimeException {

    private final ErrorCode errorCode;

    /** 응답의 {@code error.details}로 나가는 값. 없으면 비어 있다. */
    private final Map<String, ?> details;

    public BusinessException(ErrorCode errorCode) {
        this(errorCode, errorCode.getMessage(), Map.of());
    }

    public BusinessException(ErrorCode errorCode, String message) {
        this(errorCode, message, Map.of());
    }

    /** 응답에 더 알려 줄 값이 있을 때. 예: {@code Map.of("provider", "KAKAO")} */
    public BusinessException(ErrorCode errorCode, Map<String, ?> details) {
        this(errorCode, errorCode.getMessage(), details);
    }

    public BusinessException(ErrorCode errorCode, String message, Map<String, ?> details) {
        super(message);
        this.errorCode = errorCode;
        this.details = Map.copyOf(details);
    }
}
