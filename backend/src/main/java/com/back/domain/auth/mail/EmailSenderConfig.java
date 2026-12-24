package com.back.domain.auth.mail;

import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.env.Environment;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.util.StringUtils;

/**
 * 인증 메일을 어떻게 보낼지 정한다.
 *
 * <p>메일 계정이 있으면 실제로 보낸다. 없으면 local, test 에서만 로그로 대신하고, 그 밖의 환경(배포)에서는 앱을 켜지 않는다. 배포에서 로그로
 * 대신하면 인증 코드가 로그에 남고 아무도 가입할 수 없다.
 */
@Slf4j
@Configuration
class EmailSenderConfig {

    @Bean
    EmailSender emailSender(
            JavaMailSender mailSender,
            Environment environment,
            @Value("${spring.mail.username:}") String username,
            @Value("${spring.mail.password:}") String password) {
        boolean hasUsername = StringUtils.hasText(username);
        boolean hasPassword = StringUtils.hasText(password);
        if (hasUsername && hasPassword) {
            return new SmtpEmailSender(mailSender, username);
        }
        if (hasUsername || hasPassword || !environment.matchesProfiles("local", "test")) {
            throw new IllegalStateException("메일 계정이 없습니다. MAIL_USERNAME 과 MAIL_PASSWORD 를 모두 넣어 주세요.");
        }
        log.info("메일 계정이 없어 인증 메일을 보내지 않고 로그에 남깁니다.");
        return new LoggingEmailSender();
    }
}
