package com.back.domain.user.controller;

import com.back.domain.auth.controller.RefreshTokenCookie;
import com.back.domain.user.dto.MyAccountResponse;
import com.back.domain.user.dto.MyAccountUpdateRequest;
import com.back.domain.user.dto.PasswordChangeRequest;
import com.back.domain.user.service.MyAccountService;
import com.back.global.response.ApiResponse;
import com.back.global.security.LoginUser;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseCookie;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** 내 계정 (명세 1-10, 1-11, 1-12). */
@RestController
@RequestMapping("/api/v1/users/me")
@RequiredArgsConstructor
public class MyAccountController {

    private final MyAccountService myAccountService;
    private final RefreshTokenCookie refreshTokenCookie;

    /** 1-10. 마이페이지의 내 계정과 위쪽 메뉴의 프로필에 쓴다. */
    @GetMapping
    public ApiResponse<MyAccountResponse> get(@AuthenticationPrincipal LoginUser loginUser) {
        return ApiResponse.ok(myAccountService.get(loginUser.id()));
    }

    /** 1-11. 닉네임과 화면 설정 가운데 보낸 칸만 바꾼다. */
    @PatchMapping
    public ApiResponse<MyAccountResponse> update(
            @AuthenticationPrincipal LoginUser loginUser, @Valid @RequestBody MyAccountUpdateRequest request) {
        return ApiResponse.ok(myAccountService.update(loginUser.id(), request));
    }

    /** 1-12. 다른 기기는 모두 로그아웃된다. 지금 기기는 새 Refresh 토큰을 쿠키로 받아 로그인을 이어 간다. */
    @PatchMapping("/password")
    public ResponseEntity<Void> changePassword(
            @AuthenticationPrincipal LoginUser loginUser, @Valid @RequestBody PasswordChangeRequest request) {
        ResponseCookie cookie = myAccountService
                .changePassword(loginUser.id(), request)
                .map(tokens -> refreshTokenCookie.issue(tokens.refreshToken()))
                .orElseGet(refreshTokenCookie::expire);
        return ResponseEntity.noContent()
                .header(HttpHeaders.SET_COOKIE, cookie.toString())
                .build();
    }
}
