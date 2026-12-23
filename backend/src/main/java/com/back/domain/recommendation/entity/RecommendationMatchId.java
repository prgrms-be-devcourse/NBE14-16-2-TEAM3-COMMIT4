package com.back.domain.recommendation.entity;

/** recommendation_matches 의 기본 키: 사용자 id, 공고 id, 요건 id. 이름은 엔티티의 칸 이름과 같아야 해서 Id 를 붙이지 않는다. */
public record RecommendationMatchId(Long userId, Long postingId, Long requirement) {}
