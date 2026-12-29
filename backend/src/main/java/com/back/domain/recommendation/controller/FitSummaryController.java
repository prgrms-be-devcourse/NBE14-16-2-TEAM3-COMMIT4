package com.back.domain.recommendation.controller;

import com.back.domain.recommendation.dto.FitSummaryResponse;
import com.back.domain.recommendation.service.FitSummaryService;
import com.back.global.response.ApiResponse;
import com.back.global.security.LoginUser;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@Tag(name = "맞춤 요약")
@RestController
@RequestMapping("/api/v1")
@RequiredArgsConstructor
public class FitSummaryController {

    private final FitSummaryService fitSummaryService;

    @Operation(
            summary = "맞춤 요약",
            description = "추천 점수가 아직 없거나 낡았으면 계산을 시작하고 202 와 status: CALCULATING 을 준다. 잠시 뒤 다시 부른다.")
    @GetMapping("/postings/{postingId}/fit-summary")
    public ResponseEntity<ApiResponse<?>> get(
            @AuthenticationPrincipal LoginUser loginUser, @PathVariable Long postingId) {
        Optional<FitSummaryResponse> summary = fitSummaryService.get(loginUser.id(), postingId);
        if (summary.isPresent()) {
            return ResponseEntity.ok(ApiResponse.ok(summary.get()));
        }
        return ResponseEntity.accepted().body(ApiResponse.ok(new FitSummaryResponse.Calculating("CALCULATING")));
    }
}
