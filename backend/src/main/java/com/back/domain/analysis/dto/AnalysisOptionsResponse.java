package com.back.domain.analysis.dto;

import com.back.domain.ai.dto.AiUsage;
import com.fasterxml.jackson.annotation.JsonProperty;
import java.util.List;

/** 분석 창을 열 때의 값 (API 명세 4-2). */
public record AnalysisOptionsResponse(
        Long postingId, Defaults defaults, Choices choices, AiUsage usage, boolean aiConsentRequired) {

    /**
     * 목록에 보여 줄 문서 버전. 내 문서의 버전과 공고 안 버전은 id 가 겹칠 수 있어 source 와 함께 쓴다.
     *
     * @param readable 파일에서 글자를 읽었는지. false 면 분석 대상으로 고를 수 없다.
     */
    public record Option(Source source, Long versionId, String label, boolean readable) {}

    public enum Source {
        DOCUMENT_VERSION,
        APPLICATION_VERSION
    }

    /** 종류마다 처음에 골라 둘 것. 없으면 null 이다. */
    public record Defaults(
            @JsonProperty("RESUME") Option resume,
            @JsonProperty("PORTFOLIO") Option portfolio,
            @JsonProperty("COVER_LETTER") Option coverLetter) {}

    public record Choices(
            @JsonProperty("RESUME") List<Option> resume,
            @JsonProperty("PORTFOLIO") List<Option> portfolio,
            @JsonProperty("COVER_LETTER") List<Option> coverLetter) {}
}
