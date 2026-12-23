package com.back.domain.user.entity;

/** 가입할 때 동의받는 약관. */
public enum TermsType {
    /** [필수] 이용약관. */
    SERVICE,
    /** [필수] 개인정보 수집·이용. */
    PRIVACY,
    /** [선택] 추천 공고 알림 수신. */
    RECOMMEND_NOTI
}
