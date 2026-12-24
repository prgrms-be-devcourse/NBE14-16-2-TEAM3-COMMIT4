package com.back.domain.ai.client;

/** AI 호출이 실패한 까닭. 이름이 ai_call_logs.error_code 에 그대로 남는다. */
public enum AiFailure {
    /** 제한 시간 안에 답이 오지 않음. */
    TIMEOUT,
    /** AI 서비스가 요청이 너무 많다고 함. */
    RATE_LIMITED,
    /** 그 밖에 AI 서비스 쪽 오류. */
    PROVIDER_ERROR,
    /** 답이 정한 모양이 아님. */
    INVALID_RESPONSE,
    /** AI 가 답하기를 거절함. */
    REFUSED,
    /** 답이 중간에 잘림. */
    TRUNCATED,
    /** 답은 받았지만 결과를 저장하지 못함. */
    SAVE_FAILED,
    /** 서버가 꺼지는 등 기다리다 멈춤. */
    INTERRUPTED,
    /** 쓸 AI 서비스가 설정되지 않음. */
    NOT_CONFIGURED
}
