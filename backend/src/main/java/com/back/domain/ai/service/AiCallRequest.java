package com.back.domain.ai.service;

import com.back.domain.ai.entity.AiCallType;

/**
 * AI 를 한 번 부르는 요청.
 *
 * @param userId 부르는 사용자. 수집한 공고의 요건 정리만 null
 * @param documentVersionId 검토할 문서 버전. 문서 검토가 아니면 null
 * @param postingId 분석하거나 요건을 정리할 공고. 문서 검토면 null
 * @param instructions 무엇을 할지 적은 지시문
 * @param content AI 가 읽을 글
 * @param answerType 답을 담을 타입. 꼭 있어야 하는 값에는 {@code @NotNull} 같은 검증을 붙인다
 */
public record AiCallRequest<T>(
        AiCallType callType,
        Long userId,
        Long documentVersionId,
        Long postingId,
        String instructions,
        String content,
        Class<T> answerType) {

    public AiCallRequest {
        if (userId == null && callType != AiCallType.REQUIREMENT) {
            throw new IllegalArgumentException("공고 요건 정리가 아니면 부르는 사용자가 있어야 합니다.");
        }
    }

    /** 문서 내용이 로그에 남지 않게 글은 빼고 적는다. */
    @Override
    public String toString() {
        return "AiCallRequest[callType=" + callType + ", documentVersionId=" + documentVersionId + ", postingId="
                + postingId + "]";
    }
}
