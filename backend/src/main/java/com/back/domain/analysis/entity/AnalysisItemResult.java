package com.back.domain.analysis.entity;

/** 요건 하나의 분석 결과: 근거 확인, 추가 확인 필요, 근거를 찾지 못함, 문서로 확인하기 어려움. */
public enum AnalysisItemResult {
    CONFIRMED,
    NEEDS_CHECK,
    NOT_FOUND,
    HARD_TO_CONFIRM
}
