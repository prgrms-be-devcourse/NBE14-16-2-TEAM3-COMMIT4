package com.back.domain.analysis.dto;

import com.back.domain.analysis.dto.AnalysisOptionsResponse.Source;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;

/** 분석 요청 (API 명세 4-5). 종류의 값이 null 이면 그 문서는 보내지 않는다. forceNew 는 빼면 false 다. */
public record AnalysisStartRequest(
        @NotNull Long postingId, @Valid Documents documents, Boolean forceNew) {

    public record Documents(
            @Valid Selection RESUME,
            @Valid Selection PORTFOLIO,
            @Valid Selection COVER_LETTER) {}

    /** id 는 source 안에서만 겹치지 않아서 둘을 함께 받는다. */
    public record Selection(@NotNull Source source, @NotNull Long versionId) {}
}
