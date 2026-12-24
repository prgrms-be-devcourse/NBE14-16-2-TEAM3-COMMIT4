package com.back.domain.document.dto;

/** 버전 비교에서 보여 줄 범위. */
public enum CompareMode {
    /** 바뀐 줄과 앞뒤 2줄만 */
    CHANGES,
    /** 전체 */
    FULL
}
