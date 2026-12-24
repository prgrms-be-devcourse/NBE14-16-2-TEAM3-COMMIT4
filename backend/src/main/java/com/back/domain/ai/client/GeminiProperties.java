package com.back.domain.ai.client;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * Gemini 설정. 이 패키지 밖에서는 읽지 않는다.
 *
 * @param apiKey 환경 변수 GEMINI_API_KEY 로만 넣는다. 비어 있으면 Gemini 를 부르지 않는다
 * @param model 부를 모델 이름
 */
@ConfigurationProperties("app.ai.gemini")
record GeminiProperties(
        @DefaultValue("") String apiKey,
        @DefaultValue("gemini-3.5-flash-lite") String model) {

    /** 키가 로그에 남지 않게 모델만 적는다. */
    @Override
    public String toString() {
        return "GeminiProperties[model=" + model + "]";
    }
}
