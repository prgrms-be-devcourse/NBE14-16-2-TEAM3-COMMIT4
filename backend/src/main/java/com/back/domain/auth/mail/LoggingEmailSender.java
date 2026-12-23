package com.back.domain.auth.mail;

import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

/**
 * 메일을 보내지 않고 서버 로그에 코드를 찍는다. 메일 서비스가 정해질 때까지 쓰는 임시 구현이다.
 *
 * <p>인증 코드가 로그에 남으므로 배포 전에 실제로 보내는 구현으로 바꿔야 한다.
 */
@Slf4j
@Component
public class LoggingEmailSender implements EmailSender {

    @Override
    public void sendSignupCode(String email, String code) {
        log.info("[메일 대신 로그] 가입 인증 코드: {} → {}", email, code);
    }
}
