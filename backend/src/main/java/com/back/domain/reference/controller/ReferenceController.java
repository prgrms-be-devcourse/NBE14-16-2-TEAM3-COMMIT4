package com.back.domain.reference.controller;

import com.back.domain.reference.dto.ReferenceResponse;
import com.back.domain.reference.dto.SkillResponse;
import com.back.domain.reference.service.ReferenceService;
import com.back.global.response.ApiResponse;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** 화면에서 고를 보기를 주는 공개 API. 로그인하지 않아도 부를 수 있다(SecurityConfig 의 PUBLIC_PATHS). */
@Tag(name = "기준 데이터")
@RestController
@RequestMapping("/api/v1")
@RequiredArgsConstructor
public class ReferenceController {

    private final ReferenceService referenceService;

    @Operation(summary = "스킬 목록", description = "query 가 이름이나 다른 이름에 들어간 스킬을 대표 이름으로 준다. query 가 없으면 전부 준다.")
    @GetMapping("/skills")
    public ApiResponse<List<SkillResponse>> skills(@RequestParam(required = false) String query) {
        return ApiResponse.ok(referenceService.findSkills(query));
    }

    @Operation(summary = "지역 목록")
    @GetMapping("/regions")
    public ApiResponse<List<ReferenceResponse>> regions() {
        return ApiResponse.ok(referenceService.findRegions());
    }

    @Operation(summary = "인재상 꼬리표 목록")
    @GetMapping("/talent-tags")
    public ApiResponse<List<ReferenceResponse>> talentTags() {
        return ApiResponse.ok(referenceService.findTalentTags());
    }
}
