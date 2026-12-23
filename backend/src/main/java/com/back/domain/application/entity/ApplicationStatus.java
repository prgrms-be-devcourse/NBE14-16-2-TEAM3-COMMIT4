package com.back.domain.application.entity;

/** 지원의 진행 단계. PREPARING 이 아니면 붙인 문서가 잠긴다. */
public enum ApplicationStatus {
    PREPARING,
    APPLIED,
    DOC_PASSED,
    INTERVIEW,
    FINAL_PASSED,
    REJECTED
}
