package com.back.domain.analysis.service;

import com.back.domain.analysis.entity.AnalysisItemResult;
import com.fasterxml.jackson.annotation.JsonCreator;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import java.util.List;

/** AI 의 답. 문서 종류는 엉뚱한 값이 와도 답 전체를 버리지 않게 글자로 받는다. */
public record AnalysisAnswer(@NotNull List<@NotNull @Valid Item> items) {

    /** 지시문은 {@code {"items": [...]}} 를 말하지만 바깥 객체 없이 배열만 오기도 한다. 요건이 다 있는지는 받는 쪽이 똑같이 본다. */
    @JsonCreator(mode = JsonCreator.Mode.DELEGATING)
    static AnalysisAnswer fromArray(List<Item> items) {
        return new AnalysisAnswer(items);
    }

    public record Item(
            @NotNull Long requirementId,
            @NotNull AnalysisItemResult result,
            String documentQuote,
            String evidenceDocType,
            String suggestion,
            String suggestDocType) {}
}
