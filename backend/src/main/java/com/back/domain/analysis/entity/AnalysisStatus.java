package com.back.domain.analysis.entity;

/** 저장된 분석의 상태. 진행 중과 실패는 DB 에 남기지 않는다. */
public enum AnalysisStatus {
    DONE,
    UNAVAILABLE
}
