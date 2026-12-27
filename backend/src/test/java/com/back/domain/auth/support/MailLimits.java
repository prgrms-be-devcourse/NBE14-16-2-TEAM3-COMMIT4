package com.back.domain.auth.support;

import org.springframework.data.redis.core.StringRedisTemplate;

/** 인증 메일 횟수를 0 으로 되돌린다. Redis 를 함께 쓰는 다른 테스트가 보낸 메일도 세어지므로, 메일을 보내는 테스트는 시작할 때 부른다. */
public final class MailLimits {

    private MailLimits() {}

    public static void clear(StringRedisTemplate redis) {
        redis.delete(redis.keys("auth:mail-limit:*"));
    }
}
