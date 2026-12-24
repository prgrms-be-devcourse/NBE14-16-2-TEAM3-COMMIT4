package com.back.domain.career.controller;

import com.back.domain.career.dto.CareerProfileResponse;
import com.back.domain.career.dto.CareerProfileSaveRequest;
import com.back.domain.career.service.CareerProfileService;
import com.back.global.response.ApiResponse;
import com.back.global.security.LoginUser;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@Tag(name = "커리어 프로필")
@RestController
@RequestMapping("/api/v1/users/me/career-profile")
@RequiredArgsConstructor
public class CareerProfileController {

    private final CareerProfileService careerProfileService;

    @Operation(summary = "커리어 프로필 보기", description = "아직 없으면 빈 목록과 null 을 준다.")
    @GetMapping
    public ApiResponse<CareerProfileResponse> get(@AuthenticationPrincipal LoginUser loginUser) {
        return ApiResponse.ok(careerProfileService.get(loginUser.id()));
    }

    @Operation(summary = "커리어 프로필 저장", description = "전체를 바꾼다. 휴대폰 인증을 마쳐야 한다.")
    @PutMapping
    public ApiResponse<CareerProfileResponse> save(
            @AuthenticationPrincipal LoginUser loginUser, @Valid @RequestBody CareerProfileSaveRequest request) {
        return ApiResponse.ok(careerProfileService.save(loginUser.id(), request));
    }
}
