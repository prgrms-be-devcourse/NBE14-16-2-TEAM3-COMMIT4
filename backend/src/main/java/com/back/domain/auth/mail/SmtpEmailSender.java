package com.back.domain.auth.mail;

import jakarta.mail.MessagingException;
import jakarta.mail.internet.MimeMessage;
import java.io.UnsupportedEncodingException;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import lombok.RequiredArgsConstructor;
import org.springframework.mail.MailPreparationException;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.mail.javamail.MimeMessageHelper;

/** 메일 서버(SMTP)로 실제로 보낸다. 코드와 링크는 로그에 남기지 않는다. */
@RequiredArgsConstructor
class SmtpEmailSender implements EmailSender {

    private static final String SERVICE_NAME = "최최종";

    private final JavaMailSender mailSender;
    private final String from;

    @Override
    public void sendSignupCode(String email, String code, Duration validFor) {
        send(email, "가입 인증 코드", """
                %s 가입 인증 코드예요.

                %s

                가입 화면에 이 코드를 입력해 주세요. %d분 동안 쓸 수 있어요.
                직접 요청하지 않았다면 이 메일을 무시해 주세요.
                """.formatted(SERVICE_NAME, code, validFor.toMinutes()));
    }

    @Override
    public void sendPasswordResetLink(String email, String link, Duration validFor) {
        send(email, "비밀번호 재설정", """
                아래 링크에서 새 비밀번호를 정해 주세요. %d분 동안 쓸 수 있어요.

                %s

                직접 요청하지 않았다면 이 메일을 무시해 주세요. 비밀번호는 바뀌지 않아요.
                링크를 다른 사람에게 알려 주지 마세요.
                """.formatted(validFor.toMinutes(), link));
    }

    private void send(String to, String subject, String text) {
        MimeMessage message = mailSender.createMimeMessage();
        try {
            MimeMessageHelper helper = new MimeMessageHelper(message, StandardCharsets.UTF_8.name());
            helper.setFrom(from, SERVICE_NAME);
            helper.setTo(to);
            helper.setSubject("[" + SERVICE_NAME + "] " + subject);
            helper.setText(text);
        } catch (MessagingException | UnsupportedEncodingException e) {
            throw new MailPreparationException("메일을 만들지 못했습니다.", e);
        }
        mailSender.send(message);
    }
}
