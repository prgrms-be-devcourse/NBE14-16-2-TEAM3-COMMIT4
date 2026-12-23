package com.back.domain.ai.client;

import com.back.domain.ai.entity.AiCallType;

/**
 * AI 에 보내는 것.
 *
 * @param instructions 무엇을 할지 적은 지시문
 * @param content 읽을 글. 문서나 공고 본문
 * @param answerType 답의 모양. 답은 이 타입의 JSON 이어야 한다
 */
public record AiPrompt(AiCallType callType, String instructions, String content, Class<?> answerType) {

    /** 문서 내용이 로그에 남지 않게 글은 빼고 적는다. */
    @Override
    public String toString() {
        return "AiPrompt[callType=" + callType + ", answerType=" + answerType.getSimpleName() + "]";
    }
}
