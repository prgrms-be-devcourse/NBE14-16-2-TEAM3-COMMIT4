package com.back.domain.analysis.service;

import com.back.domain.analysis.entity.AnalysisItemResult;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import java.util.List;

/** AI 의 답. 문서 종류는 엉뚱한 값이 와도 답 전체를 버리지 않게 글자로 받는다. */
public record AnalysisAnswer(@NotNull List<@NotNull @Valid Item> items) {

    public record Item(
            @NotNull Long requirementId,
            @NotNull AnalysisItemResult result,
            String documentQuote,
            String evidenceDocType,
            String suggestion,
            String suggestDocType) {}
}
