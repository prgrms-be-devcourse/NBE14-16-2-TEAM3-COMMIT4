package com.back.domain.analysis.controller;

import com.back.domain.analysis.dto.AnalysisCurrentResponse;
import com.back.domain.analysis.dto.AnalysisOptionsResponse;
import com.back.domain.analysis.dto.AnalysisResultResponse;
import com.back.domain.analysis.dto.AnalysisStartRequest;
import com.back.domain.analysis.dto.AnalysisSummaryResponse;
import com.back.domain.analysis.dto.ReusedAnalysisResponse;
import com.back.domain.analysis.service.AnalysisOptionsService;
import com.back.domain.analysis.service.AnalysisQueryService;
import com.back.domain.analysis.service.AnalysisRequestService;
import com.back.domain.analysis.service.AnalysisStatusService;
import com.back.global.response.ApiResponse;
import com.back.global.response.CursorPageResponse;
import com.back.global.security.LoginUser;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/analyses")
@RequiredArgsConstructor
public class AnalysisController {

    private final AnalysisQueryService queryService;
    private final AnalysisOptionsService optionsService;
    private final AnalysisRequestService requestService;
    private final AnalysisStatusService statusService;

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

    @PostMapping
    public ResponseEntity<ApiResponse<?>> start(
            @AuthenticationPrincipal LoginUser loginUser, @Valid @RequestBody AnalysisStartRequest request) {
        AnalysisRequestService.Started started = requestService.start(loginUser.id(), request);
        if (started.reusedAnalysisId() == null) {
            return ResponseEntity.accepted().body(ApiResponse.ok(started.accepted()));
        }
        return ResponseEntity.ok(ApiResponse.ok(
                new ReusedAnalysisResponse(queryService.getResult(loginUser.id(), started.reusedAnalysisId()), true)));
    }

    @GetMapping("/current")
    public ApiResponse<AnalysisCurrentResponse> current(@AuthenticationPrincipal LoginUser loginUser) {
        return ApiResponse.ok(statusService.current(loginUser.id()));
    }

    @GetMapping("/{analysisId}")
    public ApiResponse<AnalysisResultResponse> result(
            @AuthenticationPrincipal LoginUser loginUser, @PathVariable long analysisId) {
        return ApiResponse.ok(queryService.getResult(loginUser.id(), analysisId));
    }
}
