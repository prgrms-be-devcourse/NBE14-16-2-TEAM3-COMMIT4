package com.back.domain.recommendation.service;

/** 회원과 공고 하나의 계산 결과. 점수가 있는 것은 {@link #SCORED} 뿐이다. */
public enum RecommendationStatus {
    SCORED,
    NOT_ENOUGH_REQUIREMENTS,
    CAREER_PROFILE_REQUIRED,
    BASE_RESUME_REQUIRED,
    REQUIREMENTS_NOT_READY,
    REQUIREMENTS_FAILED
}
