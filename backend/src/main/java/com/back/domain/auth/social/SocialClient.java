package com.back.domain.auth.social;

import com.back.domain.user.entity.SocialProvider;
import com.back.global.exception.BusinessException;
import com.back.global.exception.ErrorCode;

/** 소셜 쪽 서버와 이야기한다. */
public interface SocialClient {

    /**
     * 인가 코드로 사용자 정보를 받아 온다.
     *
     * @param redirectUri 프론트가 로그인 창을 열 때 쓴 주소. 다르면 소셜 쪽이 거절한다
     * @param state 네이버만 쓴다. 없으면 null
     * @throws BusinessException 코드를 받아 주지 않거나 소셜 쪽과 연결하지 못하면 {@link ErrorCode#SOCIAL_AUTH_FAILED}
     */
    SocialProfile fetchProfile(SocialProvider provider, String authorizationCode, String redirectUri, String state);
}
