package com.back.domain.auth.dto;

import com.back.domain.user.entity.User;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

/**
 * 회원가입 요청 (명세 1-2).
 *
 * <p>비밀번호와 확인이 같은지, 필수 약관에 동의했는지는 명세의 고유 에러 코드로 알려야 해서 여기서 보지 않고 서비스에서 본다.
 */
public record SignupRequest(
        @NotBlank(message = "이메일을 입력해 주세요.")
        @Email(message = "이메일 형식이 아니에요.")
        @Size(max = 255, message = "이메일은 255자까지 쓸 수 있어요.")
        String email,

        @NotBlank(message = "인증 코드를 입력해 주세요.") String emailCode,

        @NotBlank(message = "닉네임을 입력해 주세요.")
        @Size(max = User.NICKNAME_MAX_LENGTH, message = "닉네임은 12자까지 쓸 수 있어요.")
        // (?U): 전각 공백(U+3000), 줄 바꿈 없는 공백(U+00A0) 같은 유니코드 공백도 막는다.
        // 공백은 아니지만 눈에 보이지 않는 글자도 막는다: 폭 없는 공백(U+200B) 같은 서식 문자,
        // 한글 채움 문자(U+115F, U+1160, U+3164, U+FFA0), 점자 빈칸(U+2800). 자세한 것은 NICKNAME_RULE.
        @Pattern(regexp = NICKNAME_RULE, message = "닉네임에 공백이나 보이지 않는 글자를 쓸 수 없어요.")
        String nickname,

        @NotBlank(message = "비밀번호를 입력해 주세요.")
        @Size(max = PASSWORD_MAX_LENGTH, message = "비밀번호는 64자까지 쓸 수 있어요.")
        @MaxUtf8Bytes(value = PASSWORD_MAX_BYTES, message = "비밀번호가 너무 길어요. 한글은 24자까지 쓸 수 있어요.")
        @Pattern(regexp = PASSWORD_RULE, message = "비밀번호는 8자 이상이고 대문자, 소문자, 숫자, 특수문자가 모두 들어가야 해요.")
        String password,

        @NotBlank(message = "비밀번호 확인을 입력해 주세요.") String passwordConfirm,
        @NotNull(message = "약관 동의 값이 필요해요.") @Valid Agreements agreements) {

    /** 눈에 보이는 글자 하나. 공백, 서식 문자, 결합 문자, 한글 채움 문자, 점자 빈칸이 아니다. */
    private static final String VISIBLE = "[^\\s\\p{Cf}\\p{M}\\u115F\\u1160\\u3164\\uFFA0\\u2800]";

    /**
     * 닉네임 규칙. 보이는 글자로 시작하고, 그 뒤에는 보이는 글자와 결합 문자(이모지 색 바꾸기 등)만 온다.
     *
     * <p>이모지를 잇는 글자(ZWJ, U+200D)는 서식 문자지만 👨‍👩‍👧 같은 이모지에 쓰이므로 보이는 글자 사이에서만 허락한다.
     *
     * <p>반복은 {@code *+}(되돌아가지 않음)로 쓴다. 그냥 {@code *} 이면 자바가 글자마다 고른 갈래를 스택에 쌓아, 아주 긴 값에서
     * StackOverflowError(500)가 난다. {@code @Size} 를 넘는 값에도 이 검사는 함께 돌기 때문이다. 두 갈래는 첫 글자부터 겹치지 않아서
     * 되돌아갈 일이 없으므로 결과는 같다.
     */
    public static final String NICKNAME_RULE = "(?U)^" + VISIBLE + "(?:\\p{M}|\\u200D?" + VISIBLE + ")*+$";

    /** 8자 이상, 대문자·소문자·숫자·특수문자(영문, 숫자, 공백이 아닌 글자)가 모두 들어감. */
    public static final String PASSWORD_RULE = "^(?=.*[a-z])(?=.*[A-Z])(?=.*\\d)(?=.*[^A-Za-z0-9\\s]).{8,}$";

    /** 비밀번호 글자 수 한도. */
    public static final int PASSWORD_MAX_LENGTH = 64;

    /** bcrypt 가 해시할 수 있는 최대 바이트. 넘으면 해시할 때 예외가 나므로 요청에서 먼저 막는다. */
    public static final int PASSWORD_MAX_BYTES = 72;

    /**
     * 약관 동의.
     *
     * @param service [필수] 이용약관
     * @param privacy [필수] 개인정보 수집·이용
     * @param recommendNotification [선택] 추천 공고 알림 수신. 추천 공고 알림 설정의 처음 값이 된다.
     */
    public record Agreements(boolean service, boolean privacy, boolean recommendNotification) {}
}
