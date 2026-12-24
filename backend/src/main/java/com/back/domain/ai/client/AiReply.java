package com.back.domain.ai.client;

/**
 * AI 가 준 답.
 *
 * @param json 답의 본문
 * @param model 답한 모델 이름
 * @param inputTokens 보낸 토큰 수. 모르면 null
 * @param outputTokens 받은 토큰 수. 모르면 null
 */
public record AiReply(String json, String model, Integer inputTokens, Integer outputTokens) {

    /** AI 의 답이 로그에 남지 않게 본문은 빼고 적는다. */
    @Override
    public String toString() {
        return "AiReply[model=" + model + ", inputTokens=" + inputTokens + ", outputTokens=" + outputTokens + "]";
    }
}
