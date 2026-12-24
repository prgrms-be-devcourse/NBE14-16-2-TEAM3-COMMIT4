package com.back.domain.user.dto;

import com.back.domain.user.entity.Theme;
import com.back.domain.user.entity.User;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.regex.Pattern;

/**
 * 내 계정 (명세 1-10).
 *
 * @param phoneNumber {@code 010-1234-5678} 모양. 없으면 null
 * @param socialProvider 소셜로 가입했으면 {@code KAKAO}, {@code NAVER}, {@code GOOGLE}. 아니면 null
 * @param hasPassword false 면(소셜 가입) 프론트가 비밀번호 바꾸기 메뉴를 숨긴다.
 * @param aiConsented 외부 AI 처리에 동의했는지
 * @param careerProfileFilled 커리어 정보를 넣었는지
 */
public record MyAccountResponse(
        long id,
        String email,
        String nickname,
        boolean emailVerified,
        String phoneNumber,
        boolean phoneVerified,
        String socialProvider,
        boolean hasPassword,
        Theme theme,
        boolean aiConsented,
        boolean careerProfileFilled,
        OffsetDateTime createdAt) {

    /** DB 의 시각은 한국 시간이다 (명세 0-2). */
    private static final ZoneOffset KOREA = ZoneOffset.ofHours(9);

    private static final Pattern PHONE_DIGITS = Pattern.compile("(\\d{3})(\\d{3,4})(\\d{4})");

    public static MyAccountResponse of(User user, String socialProvider, boolean careerProfileFilled) {
        return new MyAccountResponse(
                user.getId(),
                user.getEmail(),
                user.getNickname(),
                user.isEmailVerified(),
                withHyphens(user.getPhoneNumber()),
                user.isPhoneVerified(),
                socialProvider,
                user.hasPassword(),
                user.getTheme(),
                user.getAiConsentAt() != null,
                careerProfileFilled,
                user.getCreatedAt().atOffset(KOREA));
    }

    /** 숫자만 있는 번호에 하이픈을 넣는다. 다른 모양이면 그대로 둔다. */
    private static String withHyphens(String phoneNumber) {
        return phoneNumber == null ? null : PHONE_DIGITS.matcher(phoneNumber).replaceFirst("$1-$2-$3");
    }
}
