package com.back.domain.auth.dto;

import com.back.domain.user.entity.User;

/**
 * 로그인과 가입 응답 (명세 1-2, 1-3). Refresh 토큰은 본문이 아니라 쿠키로 준다.
 *
 * @param accessToken Access 토큰. 프론트는 {@code Authorization: Bearer}로 보낸다.
 */
public record LoginResponse(String accessToken, UserSummary user) {

    public static LoginResponse of(String accessToken, User user, boolean careerProfileFilled) {
        return new LoginResponse(
                accessToken, new UserSummary(user.getId(), user.getEmail(), user.getNickname(), careerProfileFilled));
    }

    /**
     * 응답에 넣는 회원 요약.
     *
     * @param careerProfileFilled 커리어 정보를 넣었는지. 프론트가 시작하기 창을 띄울지 정할 때 쓴다.
     */
    public record UserSummary(long id, String email, String nickname, boolean careerProfileFilled) {}
}
