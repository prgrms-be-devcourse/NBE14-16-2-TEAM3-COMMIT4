package com.back.domain.recommendation.event;

/**
 * 저장해 둔 추천 점수가 낡았다는 알림. 바꾸는 쪽이 트랜잭션 안에서 내보내면 커밋된 뒤에 다시 계산한다. 트랜잭션 밖에서 내보내면 아무도 받지 않는다.
 *
 * <pre>
 * eventPublisher.publishEvent(new RecommendationStale.User(userId));
 * </pre>
 */
public sealed interface RecommendationStale {

    /** 회원의 프로필이나 베이스 문서가 바뀌었다. */
    record User(long userId) implements RecommendationStale {}

    /** 공고의 요건, 직무, 상태가 바뀌었다. */
    record Posting(long postingId) implements RecommendationStale {}

    /** 회원 한 명의 공고 하나만 점수가 없거나 낡았다. 마감 공고도 계산한다. */
    record Pair(long userId, long postingId) implements RecommendationStale {}
}
