package com.back.domain.ai.controller;

import com.back.domain.ai.dto.AiUsage;
import com.back.domain.ai.entity.AiCallType;
import com.back.domain.ai.service.AiUsageService;
import com.back.global.response.ApiResponse;
import com.back.global.security.LoginUser;
import java.util.Map;
import lombok.RequiredArgsConstructor;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequiredArgsConstructor
public class AiUsageController {

    private final AiUsageService aiUsageService;

    /** 오늘 남은 AI 횟수 (API 명세 4-3). */
    @GetMapping("/api/v1/ai-usage")
    public ApiResponse<Map<AiCallType, AiUsage>> today(@AuthenticationPrincipal LoginUser loginUser) {
        return ApiResponse.ok(aiUsageService.today(loginUser.id()));
    }
}
