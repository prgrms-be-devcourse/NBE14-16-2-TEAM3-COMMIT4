package com.back.domain.auth.config;

import com.back.domain.user.entity.SocialProvider;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * 소셜 로그인 앱 키. {@code app.auth.social} 아래 값을 읽는다. 키가 없는 제공자로는 로그인할 수 없지만 앱은 켜진다.
 */
@ConfigurationProperties(prefix = "app.auth.social")
public record SocialProperties(Client kakao, Client naver, Client google) {

    public Client of(SocialProvider provider) {
        Client client = switch (provider) {
            case KAKAO -> kakao;
            case NAVER -> naver;
            case GOOGLE -> google;
        };
        return client == null ? new Client("", "") : client;
    }

    /**
     * 제공자 하나의 앱 키.
     *
     * @param clientId 카카오는 REST API 키
     * @param clientSecret 카카오는 앱에서 껐으면 비워 둔다
     */
    public record Client(String clientId, String clientSecret) {

        public boolean isConfigured() {
            return clientId != null && !clientId.isBlank();
        }

        /** 로그에 실수로 찍혀도 비밀 값이 나오지 않게 한다. */
        @Override
        public String toString() {
            return "Client[configured=" + isConfigured() + "]";
        }
    }
}
