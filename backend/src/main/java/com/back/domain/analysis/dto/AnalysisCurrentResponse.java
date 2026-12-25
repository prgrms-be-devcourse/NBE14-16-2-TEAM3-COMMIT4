package com.back.domain.analysis.dto;

import java.time.OffsetDateTime;

/**
 * 지금 돌고 있거나 가장 최근에 끝난 분석의 상태 (API 명세 4-8).
 *
 * @param analysisId DONE, UNAVAILABLE 일 때만 있다
 * @param finishedAt PENDING 이면 null
 * @param progressPercent 시간으로 어림한 진행률. PENDING 은 0~95, DONE 과 UNAVAILABLE 은 100, FAILED 는 null
 */
public record AnalysisCurrentResponse(
        Long postingId, Status status, Long analysisId, OffsetDateTime finishedAt, Integer progressPercent) {

    public enum Status {
        PENDING,
        DONE,
        UNAVAILABLE,
        FAILED
    }
}
