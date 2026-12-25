package com.back.domain.analysis.dto;

import java.time.OffsetDateTime;

/**
 * 지금 돌고 있거나 가장 최근에 끝난 분석의 상태 (API 명세 4-8).
 *
 * @param analysisId DONE, UNAVAILABLE 일 때만 있다
 * @param finishedAt PENDING 이면 null
 */
public record AnalysisCurrentResponse(Long postingId, Status status, Long analysisId, OffsetDateTime finishedAt) {

    public enum Status {
        PENDING,
        DONE,
        UNAVAILABLE,
        FAILED
    }
}
