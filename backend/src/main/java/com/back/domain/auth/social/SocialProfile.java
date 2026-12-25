package com.back.domain.auth.social;

/**
 * 소셜 쪽에서 받은 사용자 정보.
 *
 * @param providerUserId 제공자가 이 사용자에게 준 ID
 * @param email 없으면 null. 사용자가 제공에 동의하지 않았거나, 제공자가 인증되지 않은 이메일이라고 한 경우다
 * @param emailVerified 제공자가 인증된 이메일이라고 알려 줬는지. 네이버는 알려 주지 않아 늘 false 다
 * @param nickname 없으면 null. 우리 닉네임 규칙에 맞지 않을 수 있다
 */
public record SocialProfile(String providerUserId, String email, boolean emailVerified, String nickname) {}
