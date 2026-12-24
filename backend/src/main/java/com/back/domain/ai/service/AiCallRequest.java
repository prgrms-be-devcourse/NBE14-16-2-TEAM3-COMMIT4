package com.back.domain.ai.service;

import com.back.domain.ai.entity.AiCallType;
import java.util.function.Predicate;

/**
 * AI 를 한 번 부르는 요청.
 *
 * @param userId 부르는 사용자. 수집한 공고의 요건 정리만 null
 * @param documentVersionId 검토할 문서 버전. 문서 검토가 아니면 null
 * @param postingId 분석하거나 요건을 정리할 공고. 문서 검토면 null
 * @param instructions 무엇을 할지 적은 지시문
 * @param content AI 가 읽을 글
 * @param answerType 답을 담을 타입. 꼭 있어야 하는 값에는 {@code @NotNull} 같은 검증을 붙인다
 * @param accepts 모양이 맞은 답을 받아들일지. 거짓이면 모양이 틀린 것과 같이 실패한다
 * @param skipDailyLimit 종류별 하루 한도를 보지 않는다. 첫 베이스가 될 검토에 쓴다. 동의와 하루 전체 상한은 그대로 확인한다
 */
public record AiCallRequest<T>(
        AiCallType callType,
        Long userId,
        Long documentVersionId,
        Long postingId,
        String instructions,
        String content,
        Class<T> answerType,
        Predicate<? super T> accepts,
        boolean skipDailyLimit) {

    public AiCallRequest {
        if (userId == null && callType != AiCallType.REQUIREMENT) {
            throw new IllegalArgumentException("공고 요건 정리가 아니면 부르는 사용자가 있어야 합니다.");
        }
    }

    /** 종류별 하루 한도를 보는 요청. */
    public AiCallRequest(
            AiCallType callType,
            Long userId,
            Long documentVersionId,
            Long postingId,
            String instructions,
            String content,
            Class<T> answerType,
            Predicate<? super T> accepts) {
        this(callType, userId, documentVersionId, postingId, instructions, content, answerType, accepts, false);
    }

    /** 답의 모양 말고는 더 볼 것이 없는 요청. */
    public AiCallRequest(
            AiCallType callType,
            Long userId,
            Long documentVersionId,
            Long postingId,
            String instructions,
            String content,
            Class<T> answerType) {
        this(callType, userId, documentVersionId, postingId, instructions, content, answerType, answer -> true);
    }

    /** {@code skipDailyLimit} 을 켠 같은 요청. 성공해도 횟수에 넣지 않으려면 {@link AiSaved#notCounted} 를 돌려준다. */
    public AiCallRequest<T> withoutDailyLimit() {
        return new AiCallRequest<>(
                callType, userId, documentVersionId, postingId, instructions, content, answerType, accepts, true);
    }

    /** 문서 내용이 로그에 남지 않게 글은 빼고 적는다. */
    @Override
    public String toString() {
        return "AiCallRequest[callType=" + callType + ", documentVersionId=" + documentVersionId + ", postingId="
                + postingId + "]";
    }
}
