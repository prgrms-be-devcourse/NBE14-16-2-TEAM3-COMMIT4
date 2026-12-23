package com.back.global.security;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.security.crypto.factory.PasswordEncoderFactories;
import org.springframework.security.crypto.password.PasswordEncoder;

/**
 * 비밀번호 해시. 지금은 bcrypt 로 만들고, 저장값 앞에 {@code {bcrypt}}처럼 방식 이름이 붙는다.
 *
 * <p>나중에 방식을 바꿔도 예전 해시를 그대로 검사할 수 있게 Spring Security 의 위임 인코더를 쓴다.
 */
@Configuration
public class PasswordConfig {

    @Bean
    public PasswordEncoder passwordEncoder() {
        return PasswordEncoderFactories.createDelegatingPasswordEncoder();
    }
}
