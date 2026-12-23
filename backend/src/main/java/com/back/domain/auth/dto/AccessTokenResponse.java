package com.back.domain.auth.dto;

/** 토큰 다시 받기 응답 (명세 1-4). 새 Refresh 토큰은 쿠키로 준다. */
public record AccessTokenResponse(String accessToken) {}
