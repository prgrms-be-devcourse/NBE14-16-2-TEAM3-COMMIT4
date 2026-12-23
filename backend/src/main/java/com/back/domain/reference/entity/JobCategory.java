package com.back.domain.reference.entity;

/**
 * 직무. 공고와 커리어 프로필이 같은 값을 쓴다.
 *
 * <p>모든 직군을 담도록 값이 늘거나 표로 바뀔 수 있다. 다른 코드에서 값이 이 여섯 개뿐이라고 보지 않는다.
 */
public enum JobCategory {
    BACKEND,
    FRONTEND,
    FULLSTACK,
    DATA,
    INFRA,
    MOBILE
}
