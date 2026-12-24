package com.back.domain.auth.mail;

import java.time.Duration;
import lombok.extern.slf4j.Slf4j;

/** 메일을 보내지 않고 인증 코드와 링크를 서버 로그에 그대로 남긴다. 메일 계정 없이 개발할 때만 쓴다. */
@Slf4j
class LoggingEmailSender implements EmailSender {

    @Override
    public void sendSignupCode(String email, String code, Duration validFor) {
        log.info("[메일 대신 로그] 가입 인증 코드: {} → {}", email, code);
    }

    @Override
    public void sendPasswordResetLink(String email, String link, Duration validFor) {
        log.info("[메일 대신 로그] 비밀번호 재설정 링크: {} → {}", email, link);
    }
}
