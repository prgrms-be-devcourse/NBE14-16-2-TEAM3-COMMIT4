package com.back.global.config;

import java.util.List;
import org.springframework.boot.context.properties.ConfigurationProperties;

/** 화면 주소 목록. 환경변수 {@code CORS_ALLOWED_ORIGINS}에 쉼표로 나눠 넣는다. */
@ConfigurationProperties(prefix = "app.cors")
public record CorsProperties(List<String> allowedOrigins) {

    public CorsProperties {
        allowedOrigins = allowedOrigins == null ? List.of() : List.copyOf(allowedOrigins);
    }
}
