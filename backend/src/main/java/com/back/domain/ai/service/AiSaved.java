package com.back.domain.ai.service;

/**
 * AI 의 답을 저장한 결과.
 *
 * @param value 부른 쪽이 돌려받을 값
 * @param counted 오늘 사용 횟수에 넣는지. 답을 봐야 알 수 있어서 저장할 때 정한다
 */
public record AiSaved<R>(R value, boolean counted) {

    /** 사용 횟수를 하나 쓴다. */
    public static <R> AiSaved<R> counted(R value) {
        return new AiSaved<>(value, true);
    }

    /** 성공했지만 횟수를 쓰지 않는다: 첫 베이스 검토, 분석 불가 판정, 공고 요건 정리. */
    public static <R> AiSaved<R> notCounted(R value) {
        return new AiSaved<>(value, false);
    }
}
