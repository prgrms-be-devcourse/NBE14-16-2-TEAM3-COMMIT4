package com.back.domain.auth.controller;

import com.back.domain.auth.dto.AccessTokenResponse;
import com.back.domain.auth.dto.LoginRequest;
import com.back.domain.auth.dto.LoginResponse;
import com.back.domain.auth.service.AuthService;
import com.back.domain.auth.service.AuthService.IssuedTokens;
import com.back.domain.auth.service.AuthService.LoginResult;
import com.back.global.response.ApiResponse;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.CookieValue;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** 로그인, 토큰 다시 받기, 로그아웃 (명세 1-3, 1-4, 1-5). */
@RestController
@RequestMapping("/api/v1/auth")
@RequiredArgsConstructor
public class AuthController {

    private final AuthService authService;
    private final RefreshTokenCookie refreshTokenCookie;

    /** 1-3. 공개. Refresh 토큰은 쿠키로 준다. */
    @PostMapping("/login")
    public ResponseEntity<ApiResponse<LoginResponse>> login(@Valid @RequestBody LoginRequest request) {
        LoginResult result = authService.login(request.email(), request.password());
        // TODO: 커리어 프로필(C 담당)이 생기면 넣었는지 확인한다. 그때까지는 늘 false 라 프론트가 시작하기를 띄운다.
        LoginResponse body = LoginResponse.of(result.tokens().accessToken(), result.user(), false);
        return ResponseEntity.ok()
                .header(
                        HttpHeaders.SET_COOKIE,
                        refreshTokenCookie.issue(result.tokens().refreshToken()).toString())
                .body(ApiResponse.ok(body));
    }

    /** 1-4. 쿠키의 Refresh 토큰으로 새 Access 토큰을 받는다. Refresh 토큰도 새것으로 바꾼다. */
    @PostMapping("/token/refresh")
    public ResponseEntity<ApiResponse<AccessTokenResponse>> refresh(
            @CookieValue(name = RefreshTokenCookie.NAME, required = false) String refreshToken) {
        IssuedTokens tokens = authService.refresh(refreshToken);
        return ResponseEntity.ok()
                .header(
                        HttpHeaders.SET_COOKIE,
                        refreshTokenCookie.issue(tokens.refreshToken()).toString())
                .body(ApiResponse.ok(new AccessTokenResponse(tokens.accessToken())));
    }

    /**
     * 1-5. 쿠키의 Refresh 토큰을 무효로 하고 쿠키를 지운다.
     *
     * <p>명세는 '로그인'이지만 공개로 둔다. Access 토큰이 만료된 뒤에 눌러도 Refresh 토큰이 남지 않게 하려는 것이다. 쿠키는 SameSite=Lax 라 다른
     * 사이트에서 보낸 요청에는 붙지 않는다.
     */
    @PostMapping("/logout")
    public ResponseEntity<Void> logout(
            @CookieValue(name = RefreshTokenCookie.NAME, required = false) String refreshToken) {
        authService.logout(refreshToken);
        return ResponseEntity.noContent()
                .header(HttpHeaders.SET_COOKIE, refreshTokenCookie.expire().toString())
                .build();
    }
}
