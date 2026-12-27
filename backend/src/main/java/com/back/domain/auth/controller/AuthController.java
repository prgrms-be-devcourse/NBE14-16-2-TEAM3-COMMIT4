package com.back.domain.auth.controller;

import com.back.domain.auth.dto.AccessTokenResponse;
import com.back.domain.auth.dto.EmailCodeRequest;
import com.back.domain.auth.dto.LoginRequest;
import com.back.domain.auth.dto.LoginResponse;
import com.back.domain.auth.dto.PasswordResetConfirmRequest;
import com.back.domain.auth.dto.PasswordResetRequest;
import com.back.domain.auth.dto.SignupRequest;
import com.back.domain.auth.service.AuthService;
import com.back.domain.auth.service.AuthService.IssuedTokens;
import com.back.domain.auth.service.AuthService.LoginResult;
import com.back.domain.auth.service.PasswordResetService;
import com.back.domain.auth.service.SignupService;
import com.back.domain.career.service.CareerProfileService;
import com.back.global.response.ApiResponse;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.CookieValue;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** 가입, 로그인, 토큰 다시 받기, 로그아웃, 비밀번호 재설정 (명세 1-1 ~ 1-5, 1-8, 1-9). */
@RestController
@RequestMapping("/api/v1/auth")
@RequiredArgsConstructor
public class AuthController {

    private final AuthService authService;
    private final SignupService signupService;
    private final PasswordResetService passwordResetService;
    private final RefreshTokenCookie refreshTokenCookie;
    private final CareerProfileService careerProfileService;

    /** 1-1. 공개. 가입 이메일로 6자리 코드를 보낸다. */
    @PostMapping("/email-codes")
    public ResponseEntity<Void> sendEmailCode(
            @Valid @RequestBody EmailCodeRequest request, HttpServletRequest httpRequest) {
        signupService.sendEmailCode(request.email(), httpRequest.getRemoteAddr());
        return ResponseEntity.noContent().build();
    }

    /** 1-2. 공개. 가입과 동시에 로그인한다. Refresh 토큰은 쿠키로 준다. */
    @PostMapping("/signup")
    public ResponseEntity<ApiResponse<LoginResponse>> signup(@Valid @RequestBody SignupRequest request) {
        LoginResult result = signupService.signup(request);
        // 막 가입한 회원은 커리어 정보가 없다.
        LoginResponse body = LoginResponse.of(result.tokens().accessToken(), result.user(), false);
        return ResponseEntity.status(HttpStatus.CREATED)
                .header(
                        HttpHeaders.SET_COOKIE,
                        refreshTokenCookie.issue(result.tokens().refreshToken()).toString())
                .body(ApiResponse.ok(body));
    }

    /** 1-3. 공개. Refresh 토큰은 쿠키로 준다. */
    @PostMapping("/login")
    public ResponseEntity<ApiResponse<LoginResponse>> login(@Valid @RequestBody LoginRequest request) {
        LoginResult result = authService.login(request.email(), request.password());
        boolean careerProfileFilled =
                careerProfileService.isFilled(result.user().getId());
        LoginResponse body = LoginResponse.of(result.tokens().accessToken(), result.user(), careerProfileFilled);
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

    /** 1-8. 공개. 가입한 이메일로 비밀번호 재설정 링크를 보낸다. */
    @PostMapping("/password-reset")
    public ResponseEntity<Void> sendPasswordResetLink(
            @Valid @RequestBody PasswordResetRequest request, HttpServletRequest httpRequest) {
        passwordResetService.sendResetLink(request.email(), httpRequest.getRemoteAddr());
        return ResponseEntity.noContent().build();
    }

    /** 1-9. 공개. 링크의 토큰으로 새 비밀번호를 정한다. 모든 기기에서 로그아웃된다. */
    @PostMapping("/password-reset/confirm")
    public ResponseEntity<Void> confirmPasswordReset(@Valid @RequestBody PasswordResetConfirmRequest request) {
        passwordResetService.confirm(request);
        return ResponseEntity.noContent().build();
    }
}
