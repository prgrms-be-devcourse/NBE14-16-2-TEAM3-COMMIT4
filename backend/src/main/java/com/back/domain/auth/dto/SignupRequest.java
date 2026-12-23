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
        @NotBlank(message = "이메일을 입력해 주세요.") @Email(message = "이메일 형식이 아니에요.") @Size(max = 255)
        String email,

        @NotBlank(message = "인증 코드를 입력해 주세요.") String emailCode,

        @NotBlank(message = "닉네임을 입력해 주세요.")
        @Size(max = User.NICKNAME_MAX_LENGTH, message = "닉네임은 12자까지 쓸 수 있어요.")
        // (?U): 전각 공백(U+3000), 줄 바꿈 없는 공백(U+00A0) 같은 유니코드 공백도 막는다.
        @Pattern(regexp = "(?U)^\\S+$", message = "닉네임에 공백을 쓸 수 없어요.")
        String nickname,

        @NotBlank(message = "비밀번호를 입력해 주세요.")
        @Size(max = PASSWORD_MAX_LENGTH, message = "비밀번호는 64자까지 쓸 수 있어요.")
        @MaxUtf8Bytes(value = PASSWORD_MAX_BYTES, message = "비밀번호가 너무 길어요. 한글은 24자까지 쓸 수 있어요.")
        @Pattern(regexp = PASSWORD_RULE, message = "비밀번호는 8자 이상이고 대문자, 소문자, 숫자, 특수문자가 모두 들어가야 해요.")
        String password,

        @NotBlank(message = "비밀번호 확인을 입력해 주세요.") String passwordConfirm,
        @NotNull(message = "약관 동의 값이 필요해요.") @Valid Agreements agreements) {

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
