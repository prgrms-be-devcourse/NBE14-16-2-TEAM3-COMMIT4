package com.back.domain.notification.entity;

/** 알림 종류. 화면이 이 값을 보고 어디로 갈지 정한다. */
public enum NotificationType {
    /** 일정 알림. */
    SCHEDULE,
    /** 담은 공고의 마감 알림. */
    DEADLINE,
    /** 새 추천 공고 알림. */
    RECOMMEND,
    /** 담은 공고의 내용이 바뀐 알림. */
    POSTING_CHANGED
}
