package com.back.domain.auth.mail;

import lombok.extern.slf4j.Slf4j;
import org.springframework.core.env.Environment;
import org.springframework.stereotype.Component;

/**
 * 메일을 보내지 않고 서버 로그에 남긴다. 메일 서비스가 정해질 때까지 쓰는 임시 구현이다.
 *
 * <p>local, test 프로필에서는 개발하며 코드를 볼 수 있게 그대로 찍는다. 그 밖의 환경(배포)에서는 코드는 찍지 않고 이메일은 가린다. 배포 전에는
 * 실제로 보내는 구현으로 바꿔야 한다.
 */
@Slf4j
@Component
public class LoggingEmailSender implements EmailSender {

    private final boolean showSecrets;

    public LoggingEmailSender(Environment environment) {
        this.showSecrets = environment.matchesProfiles("local", "test");
    }

    @Override
    public void sendSignupCode(String email, String code) {
        if (showSecrets) {
            log.info("[메일 대신 로그] 가입 인증 코드: {} → {}", email, code);
        } else {
            log.warn("[메일 대신 로그] 가입 인증 코드를 만들었지만 메일을 보내지 않았어요: {}", maskEmail(email));
        }
    }

    @Override
    public void sendPasswordResetLink(String email, String link) {
        if (showSecrets) {
            log.info("[메일 대신 로그] 비밀번호 재설정 링크: {} → {}", email, link);
        } else {
            log.warn("[메일 대신 로그] 비밀번호 재설정 링크를 만들었지만 메일을 보내지 않았어요: {}", maskEmail(email));
        }
    }

    /** {@code jiwon@example.com} → {@code ji***@example.com}. */
    static String maskEmail(String email) {
        int at = email.indexOf('@');
        if (at < 0) {
            return "***";
        }
        return email.substring(0, Math.min(2, at)) + "***" + email.substring(at);
    }
}
