package com.back.domain.analysis.controller;

import com.back.domain.analysis.dto.AnalysisOptionsResponse;
import com.back.domain.analysis.dto.AnalysisResultResponse;
import com.back.domain.analysis.dto.AnalysisSummaryResponse;
import com.back.domain.analysis.service.AnalysisOptionsService;
import com.back.domain.analysis.service.AnalysisQueryService;
import com.back.global.response.ApiResponse;
import com.back.global.response.CursorPageResponse;
import com.back.global.security.LoginUser;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import lombok.RequiredArgsConstructor;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/analyses")
@RequiredArgsConstructor
public class AnalysisController {

    private final AnalysisQueryService queryService;
    private final AnalysisOptionsService optionsService;

    @GetMapping
    public ApiResponse<CursorPageResponse<AnalysisSummaryResponse>> list(
            @AuthenticationPrincipal LoginUser loginUser,
            @RequestParam(required = false) Long postingId,
            @RequestParam(required = false) Long applicationId,
            @RequestParam(required = false) Long cursor,
            @RequestParam(defaultValue = "20") @Min(1) @Max(50) int size) {
        return ApiResponse.ok(queryService.getList(loginUser.id(), postingId, applicationId, cursor, size));
    }

    @GetMapping("/options")
    public ApiResponse<AnalysisOptionsResponse> options(
            @AuthenticationPrincipal LoginUser loginUser,
            @RequestParam long postingId,
            @RequestParam(required = false) Long applicationId) {
        return ApiResponse.ok(optionsService.getOptions(loginUser.id(), postingId, applicationId));
    }

    @GetMapping("/{analysisId}")
    public ApiResponse<AnalysisResultResponse> result(
            @AuthenticationPrincipal LoginUser loginUser, @PathVariable long analysisId) {
        return ApiResponse.ok(queryService.getResult(loginUser.id(), analysisId));
    }
}
