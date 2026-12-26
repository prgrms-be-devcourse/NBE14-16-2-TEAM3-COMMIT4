package com.back.domain.analysis.dto;

import com.fasterxml.jackson.annotation.JsonUnwrapped;

/** 저장된 결과를 다시 줄 때의 응답 (API 명세 4-5). 4-7 모양에 {@code reused} 를 더한다. */
public record ReusedAnalysisResponse(@JsonUnwrapped AnalysisResultResponse result, boolean reused) {}
