package com.back.domain.analysis.dto;

import java.time.OffsetDateTime;

/** 분석을 접수했다는 응답 (API 명세 4-5). 결과의 id 는 끝난 뒤에 생겨 여기에 없다. */
public record AnalysisStartResponse(Long postingId, String status, OffsetDateTime startedAt, boolean reused) {

    public static AnalysisStartResponse pending(Long postingId, OffsetDateTime startedAt) {
        return new AnalysisStartResponse(postingId, "PENDING", startedAt, false);
    }
}
