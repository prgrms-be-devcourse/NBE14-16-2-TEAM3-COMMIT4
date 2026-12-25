package com.back.domain.auth.controller;

import com.back.domain.auth.dto.LoginResponse;
import com.back.domain.auth.dto.SocialLoginRequest;
import com.back.domain.auth.dto.SocialLoginResponse;
import com.back.domain.auth.dto.SocialSignupRequest;
import com.back.domain.auth.service.AuthService.LoginResult;
import com.back.domain.auth.service.SocialLoginService;
import com.back.domain.auth.service.SocialLoginService.SocialLoginResult;
import com.back.domain.career.service.CareerProfileService;
import com.back.domain.user.entity.SocialProvider;
import com.back.global.exception.BusinessException;
import com.back.global.exception.ErrorCode;
import com.back.global.response.ApiResponse;
import jakarta.validation.Valid;
import java.util.Arrays;
import java.util.Locale;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** 소셜 로그인과 소셜 가입 마치기 (명세 1-6, 1-7). */
@RestController
@RequestMapping("/api/v1/auth/social")
@RequiredArgsConstructor
public class SocialAuthController {

    private final SocialLoginService socialLoginService;
    private final RefreshTokenCookie refreshTokenCookie;
    private final CareerProfileService careerProfileService;

    /** 1-6. 공개. 이미 가입했으면 로그인하고 Refresh 토큰을 쿠키로 준다. 처음이면 가입 토큰을 준다. */
    @PostMapping("/{provider}")
    public ResponseEntity<ApiResponse<SocialLoginResponse>> login(
            @PathVariable String provider, @Valid @RequestBody SocialLoginRequest request) {
        SocialLoginResult result = socialLoginService.login(
                toProvider(provider), request.authorizationCode(), request.redirectUri(), request.state());
        return switch (result) {
            case SocialLoginResult.LoggedIn(LoginResult login) ->
                withCookie(HttpStatus.OK, login)
                        .body(ApiResponse.ok(SocialLoginResponse.LoggedIn.of(toBody(
                                login,
                                careerProfileService.isFilled(login.user().getId())))));
            case SocialLoginResult.SignupRequired(
                    String token,
                    String email,
                    String nickname,
                    boolean emailVerificationRequired) ->
                ResponseEntity.ok(ApiResponse.ok(
                        new SocialLoginResponse.SignupRequired(token, email, nickname, emailVerificationRequired)));
        };
    }

    /** 1-7. 공개. 가입과 동시에 로그인한다. */
    @PostMapping("/signup")
    public ResponseEntity<ApiResponse<LoginResponse>> signup(@Valid @RequestBody SocialSignupRequest request) {
        LoginResult login = socialLoginService.signup(request);
        // 막 가입한 회원은 커리어 정보가 없다.
        return withCookie(HttpStatus.CREATED, login).body(ApiResponse.ok(toBody(login, false)));
    }

    private ResponseEntity.BodyBuilder withCookie(HttpStatus status, LoginResult login) {
        return ResponseEntity.status(status)
                .header(
                        HttpHeaders.SET_COOKIE,
                        refreshTokenCookie.issue(login.tokens().refreshToken()).toString());
    }

    private static LoginResponse toBody(LoginResult login, boolean careerProfileFilled) {
        return LoginResponse.of(login.tokens().accessToken(), login.user(), careerProfileFilled);
    }

    /** 주소에는 소문자로 온다. 모르는 제공자면 없는 주소이므로 404. */
    private static SocialProvider toProvider(String path) {
        return Arrays.stream(SocialProvider.values())
                .filter(provider -> provider.name().toLowerCase(Locale.ROOT).equals(path))
                .findFirst()
                .orElseThrow(() -> new BusinessException(ErrorCode.NOT_FOUND));
    }
}
