package com.back.domain.auth.dto;

import com.back.domain.auth.dto.LoginResponse.UserSummary;
import io.swagger.v3.oas.annotations.media.Schema;

/** 소셜 로그인 응답 (명세 1-6). 프론트는 signupRequired 로 둘을 가른다. */
@Schema(oneOf = {SocialLoginResponse.LoggedIn.class, SocialLoginResponse.SignupRequired.class})
public sealed interface SocialLoginResponse {

    boolean signupRequired();

    /** 이미 가입한 사용자. 로그인 응답에 signupRequired 를 더한 모양이다. */
    record LoggedIn(boolean signupRequired, String accessToken, UserSummary user) implements SocialLoginResponse {

        public static LoggedIn of(LoginResponse login) {
            return new LoggedIn(false, login.accessToken(), login.user());
        }
    }

    /**
     * 처음 온 사용자.
     *
     * @param signupToken 가입 마치기에 보낼 토큰. 10분 동안 쓸 수 있다
     * @param suggestedNickname 소셜 닉네임을 우리 규칙에 맞춘 것. 맞출 수 없으면 null
     * @param emailVerificationRequired true 면 가입 이메일 코드 (명세 1-1) 를 받아 가입 마치기에 함께 보내야 한다. 네이버가 그렇다
     */
    record SignupRequired(
            boolean signupRequired,
            String signupToken,
            String email,
            String suggestedNickname,
            boolean emailVerificationRequired)
            implements SocialLoginResponse {

        public SignupRequired(
                String signupToken, String email, String suggestedNickname, boolean emailVerificationRequired) {
            this(true, signupToken, email, suggestedNickname, emailVerificationRequired);
        }
    }
}
