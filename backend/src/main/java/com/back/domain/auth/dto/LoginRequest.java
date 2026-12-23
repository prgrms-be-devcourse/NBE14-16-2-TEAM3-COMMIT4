package com.back.domain.auth.dto;

import jakarta.validation.constraints.NotBlank;

/** 로그인 요청 (명세 1-3). */
public record LoginRequest(@NotBlank String email, @NotBlank String password) {}
