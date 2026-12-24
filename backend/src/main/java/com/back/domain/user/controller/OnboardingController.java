package com.back.domain.user.controller;

import com.back.domain.user.dto.OnboardingResponse;
import com.back.domain.user.dto.PhoneCodeRequest;
import com.back.domain.user.dto.PhoneVerifyRequest;
import com.back.domain.user.service.OnboardingService;
import com.back.domain.user.service.PhoneVerificationService;
import com.back.global.response.ApiResponse;
import com.back.global.security.LoginUser;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/** 휴대폰 인증과 시작하기 진행 상태 (명세 0-A, 0-B, 0-C). */
@RestController
@RequestMapping("/api/v1/users/me")
@RequiredArgsConstructor
public class OnboardingController {

    private final PhoneVerificationService phoneVerificationService;
    private final OnboardingService onboardingService;

    @PostMapping("/phone/codes")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void sendPhoneCode(
            @AuthenticationPrincipal LoginUser loginUser, @Valid @RequestBody PhoneCodeRequest request) {
        phoneVerificationService.sendCode(loginUser.id(), request.phoneNumber());
    }

    @PostMapping("/phone/verify")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void verifyPhone(
            @AuthenticationPrincipal LoginUser loginUser, @Valid @RequestBody PhoneVerifyRequest request) {
        phoneVerificationService.verify(loginUser.id(), request.phoneNumber(), request.code());
    }

    @GetMapping("/onboarding")
    public ApiResponse<OnboardingResponse> onboarding(@AuthenticationPrincipal LoginUser loginUser) {
        return ApiResponse.ok(onboardingService.get(loginUser.id()));
    }
}
