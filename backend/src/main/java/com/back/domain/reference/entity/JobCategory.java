package com.back.domain.reference.entity;

import lombok.Getter;
import lombok.RequiredArgsConstructor;

/**
 * 직무. 공고와 커리어 프로필이 같은 값을 쓴다.
 *
 * <p>값은 DB 에 이름 그대로 저장한다. 이미 있는 값의 이름을 바꾸거나 빼려면 저장된 값을 옮기는 마이그레이션이 필요하다.
 *
 * <p>ENGINEERING 은 소프트웨어 개발이 아니라 기계·전기·화학·바이오 같은 연구·공학이다. 직무를 알 수 없는 공고는 OTHER 가 아니라 null 이다.
 */
@Getter
@RequiredArgsConstructor
public enum JobCategory {
    BACKEND("백엔드"),
    FRONTEND("프론트엔드"),
    FULLSTACK("풀스택"),
    MOBILE("모바일"),
    DATA("데이터"),
    INFRA("인프라"),
    DEV_OTHER("기타 개발"),
    PLANNING("기획"),
    MARKETING("마케팅"),
    DESIGN("디자인"),
    CONTENT("콘텐츠"),
    HR_ADMIN("인사 총무"),
    ACCOUNTING("회계"),
    LEGAL("법무"),
    FINANCE("금융"),
    SALES("영업"),
    CUSTOMER_SUPPORT("고객 지원"),
    LOGISTICS("물류"),
    PRODUCTION("생산"),
    ENGINEERING("연구 공학"),
    CONSTRUCTION("건설"),
    HEALTHCARE("의료"),
    EDUCATION("교육"),
    PUBLIC_WELFARE("공공 복지"),
    PERSONAL_SERVICE("생활 서비스"),
    OTHER("기타");

    private final String label;
}
