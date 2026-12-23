package com.back.global.config;

import org.springframework.boot.security.autoconfigure.actuate.web.servlet.EndpointRequest;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.annotation.Order;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.web.SecurityFilterChain;

/**
 * Actuator(서버 상태, 숫자) 주소만 로그인 없이 연다. 그 밖의 주소는 {@link SecurityConfig}를 따른다.
 *
 * <p>Prometheus 는 로그인할 수 없어서 필요하다. Actuator 는 서비스 포트가 아니라 관리용 포트에만 있고, 그 포트는 내 컴퓨터 안에서만
 * 열린다(application.yml 의 management). 어떤 주소를 열지도 거기서 정한다. 관리용 포트를 밖에 열게 되면 이 설정을 함께 바꿔야 한다.
 */
@Configuration
public class ActuatorSecurityConfig {

    @Bean
    @Order(1)
    public SecurityFilterChain actuatorSecurityFilterChain(HttpSecurity http) throws Exception {
        http.securityMatcher(EndpointRequest.toAnyEndpoint())
                .authorizeHttpRequests(auth -> auth.anyRequest().permitAll());
        return http.build();
    }
}
