package com.back.domain.analysis.controller;

import com.back.domain.analysis.dto.AnalysisResultResponse;
import com.back.domain.analysis.dto.AnalysisSummaryResponse;
import com.back.domain.analysis.service.AnalysisQueryService;
import com.back.global.response.ApiResponse;
import com.back.global.response.CursorPageResponse;
import com.back.global.security.LoginUser;
import lombok.RequiredArgsConstructor;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/analyses")
@RequiredArgsConstructor
public class AnalysisController {

    private final AnalysisQueryService queryService;

    @GetMapping
    public ApiResponse<CursorPageResponse<AnalysisSummaryResponse>> list(@AuthenticationPrincipal LoginUser loginUser) {
        return ApiResponse.ok(queryService.getList(loginUser.id()));
    }

    @GetMapping("/{analysisId}")
    public ApiResponse<AnalysisResultResponse> result(
            @AuthenticationPrincipal LoginUser loginUser, @PathVariable long analysisId) {
        return ApiResponse.ok(queryService.getResult(loginUser.id(), analysisId));
    }
}
