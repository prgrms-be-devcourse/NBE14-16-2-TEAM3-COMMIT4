package com.back.domain.ai.client;

import lombok.Getter;

/**
 * AI 호출 실패.
 *
 * <p>원래 예외의 메시지에는 문서나 답의 조각이 섞일 수 있다. 로그로 새지 않게 까닭만 담고 원래 예외는 잇지 않는다.
 */
@Getter
public class AiCallException extends RuntimeException {

    private final AiFailure failure;

    /** 답한 모델. 모르면 null. */
    private final String model;

    /** 실패했어도 쓴 토큰 수. 모르면 null. */
    private final Integer inputTokens;

    private final Integer outputTokens;

    public AiCallException(AiFailure failure) {
        this(failure, null, null, null);
    }

    public AiCallException(AiFailure failure, String model, Integer inputTokens, Integer outputTokens) {
        super("AI 호출 실패: " + failure);
        this.failure = failure;
        this.model = model;
        this.inputTokens = inputTokens;
        this.outputTokens = outputTokens;
    }
}
