package com.back.domain.user.dto;

import com.back.domain.auth.dto.SignupRequest;
import com.back.domain.user.entity.Theme;
import com.back.domain.user.entity.User;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

/** 닉네임, 화면 설정 바꾸기 요청 (명세 1-11). 바꿀 칸만 보낸다. 없거나 null 인 칸은 그대로 둔다. 닉네임 규칙은 가입(1-2)과 같다. */
public record MyAccountUpdateRequest(
        @Size(min = 1, message = "닉네임을 입력해 주세요.")
        @Size(max = User.NICKNAME_MAX_LENGTH, message = "닉네임은 12자까지 쓸 수 있어요.")
        @Pattern(regexp = SignupRequest.NICKNAME_RULE, message = "닉네임에 공백이나 보이지 않는 글자를 쓸 수 없어요.")
        String nickname,

        Theme theme) {}
