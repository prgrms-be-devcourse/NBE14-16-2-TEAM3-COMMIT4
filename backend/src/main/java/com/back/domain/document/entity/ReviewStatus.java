package com.back.domain.document.entity;

/** 검토 상태: 검토 중, 끝남, 실패. DB 에 저장하지 않고 볼 때마다 만든다. */
public enum ReviewStatus {
    PROCESSING,
    DONE,
    FAILED
}
