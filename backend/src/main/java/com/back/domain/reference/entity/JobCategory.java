package com.back.domain.reference.entity;

/**
 * 직무. 공고와 커리어 프로필이 같은 값을 쓴다.
 *
 * <p>값은 DB 에 이름 그대로 저장한다. 이미 있는 값의 이름을 바꾸거나 빼려면 저장된 값을 옮기는 마이그레이션이 필요하다.
 *
 * <p>ENGINEERING 은 소프트웨어 개발이 아니라 기계·전기·화학·바이오 같은 연구·공학이다. 직무를 알 수 없는 공고는 OTHER 가 아니라 null 이다.
 */
public enum JobCategory {
    BACKEND,
    FRONTEND,
    FULLSTACK,
    MOBILE,
    DATA,
    INFRA,
    DEV_OTHER,
    PLANNING,
    MARKETING,
    DESIGN,
    CONTENT,
    HR_ADMIN,
    ACCOUNTING,
    LEGAL,
    FINANCE,
    SALES,
    CUSTOMER_SUPPORT,
    LOGISTICS,
    PRODUCTION,
    ENGINEERING,
    CONSTRUCTION,
    HEALTHCARE,
    EDUCATION,
    PUBLIC_WELFARE,
    PERSONAL_SERVICE,
    OTHER
}
