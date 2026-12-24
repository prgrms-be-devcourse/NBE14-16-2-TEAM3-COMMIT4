package com.back.domain.ai.client;

import com.back.domain.ai.config.AiProperties;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import tools.jackson.databind.ObjectMapper;

/** 쓸 AI 창구를 고른다. AI 서비스를 바꿀 때는 여기와 그 구현만 바꾼다. */
@Configuration
@EnableConfigurationProperties(GeminiProperties.class)
class AiClientConfig {

    @Bean
    AiClient aiClient(GeminiProperties gemini, AiProperties properties, ObjectMapper objectMapper) {
        if (gemini.apiKey().isBlank()) {
            return new DisabledAiClient();
        }
        return new GeminiAiClient(GeminiAiClient.BASE_URL, gemini, properties.timeout(), objectMapper);
    }
}
