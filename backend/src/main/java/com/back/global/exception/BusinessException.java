package com.back.global.exception;

import lombok.Getter;

/** 서비스 규칙을 어겼을 때 던지는 예외. {@link GlobalExceptionHandler}가 에러 응답으로 바꾼다. */
@Getter
public class BusinessException extends RuntimeException {

    private final ErrorCode errorCode;

    public BusinessException(ErrorCode errorCode) {
        super(errorCode.getMessage());
        this.errorCode = errorCode;
    }

    public BusinessException(ErrorCode errorCode, String message) {
        super(message);
        this.errorCode = errorCode;
    }
}
