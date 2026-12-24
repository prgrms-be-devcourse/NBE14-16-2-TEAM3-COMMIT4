package com.back.domain.posting.dto;

/** 목록에서 고르는 경력 구간 (API 명세 2-1). max 가 null 이면 상한이 없다. */
public enum CareerRange {
    NEW(0, 0),
    Y1_3(1, 3),
    Y4_6(4, 6),
    Y7_PLUS(7, null);

    private final int min;
    private final Integer max;

    CareerRange(int min, Integer max) {
        this.min = min;
        this.max = max;
    }

    public int min() {
        return min;
    }

    public Integer max() {
        return max;
    }
}
