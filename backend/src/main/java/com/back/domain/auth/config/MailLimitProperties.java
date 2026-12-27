package com.back.domain.auth.config;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * 최근 24시간 동안 보낼 수 있는 인증 메일 수 (app.auth.mail-limit).
 *
 * <p>Gmail 은 24시간에 500통까지 보낸다. 가입 코드가 {@code signup} 까지만 쓰게 해서, 누군가 가입 코드를 많이 요청해도 비밀번호 재설정 메일이 나갈 자리({@code
 * total - signup})를 남긴다.
 *
 * @param perIp 한 IP 에서 보낼 수 있는 수. 가입 코드와 재설정 메일을 합쳐 센다. 학교나 회사는 여러 사람이 IP 하나를 함께 쓴다
 * @param signup 서버 전체에서 보낸 메일이 이만큼이면 가입 코드를 더 보내지 않는다
 * @param total 서버 전체에서 보낼 수 있는 수
 */
@ConfigurationProperties("app.auth.mail-limit")
public record MailLimitProperties(
        @DefaultValue("30") int perIp,
        @DefaultValue("300") int signup,
        @DefaultValue("400") int total) {

    public MailLimitProperties {
        if (perIp < 1 || signup < 1 || total < signup) {
            throw new IllegalArgumentException("app.auth.mail-limit 은 모두 1 이상이고 signup 은 total 이하여야 합니다.");
        }
    }
}
