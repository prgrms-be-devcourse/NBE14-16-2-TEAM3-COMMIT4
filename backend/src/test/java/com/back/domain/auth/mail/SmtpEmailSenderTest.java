package com.back.domain.auth.mail;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import jakarta.mail.Message;
import jakarta.mail.Session;
import jakarta.mail.internet.InternetAddress;
import jakarta.mail.internet.MimeMessage;
import java.time.Duration;
import java.util.Properties;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.mail.MailSendException;
import org.springframework.mail.javamail.JavaMailSender;

@ExtendWith(OutputCaptureExtension.class)
class SmtpEmailSenderTest {

    private final JavaMailSender mailSender = mock(JavaMailSender.class);
    private final MimeMessage message = new MimeMessage(Session.getInstance(new Properties()));
    private final EmailSender emailSender = new SmtpEmailSender(mailSender, "team@example.com");

    @BeforeEach
    void setUp() {
        when(mailSender.createMimeMessage()).thenReturn(message);
    }

    @Test
    @DisplayName("가입 메일에 코드와 유효 시간을 담아 받는 사람에게만 보낸다. 코드는 로그에 남지 않는다")
    void signupCode(CapturedOutput output) throws Exception {
        emailSender.sendSignupCode("jiwon@example.com", "012345", Duration.ofMinutes(10));

        verify(mailSender).send(message);
        assertThat(message.getSubject()).isEqualTo("[최최종] 가입 인증 코드");
        assertThat(message.getAllRecipients()).containsExactly(new InternetAddress("jiwon@example.com"));
        assertThat(message.getRecipients(Message.RecipientType.TO)).hasSize(1);
        InternetAddress from = (InternetAddress) message.getFrom()[0];
        assertThat(from.getAddress()).isEqualTo("team@example.com");
        assertThat(from.getPersonal()).isEqualTo("최최종");
        assertThat((String) message.getContent()).contains("012345", "10분");
        assertThat(output).doesNotContain("012345");
    }

    @Test
    @DisplayName("재설정 메일에 링크가 한 줄로 그대로 들어간다. 링크는 로그에 남지 않는다")
    void passwordResetLink(CapturedOutput output) throws Exception {
        String link = "https://example.com/reset-password?token=abc_DEF-123";

        emailSender.sendPasswordResetLink("jiwon@example.com", link, Duration.ofMinutes(30));

        verify(mailSender).send(message);
        assertThat(message.getSubject()).isEqualTo("[최최종] 비밀번호 재설정");
        assertThat(((String) message.getContent()).lines()).contains(link);
        assertThat((String) message.getContent()).contains("30분");
        assertThat(output).doesNotContain("abc_DEF-123");
    }

    @Test
    @DisplayName("보내지 못하면 예외가 부른 쪽으로 간다")
    void failure() {
        doThrow(new MailSendException("연결 실패")).when(mailSender).send(any(MimeMessage.class));

        assertThatThrownBy(() -> emailSender.sendSignupCode("jiwon@example.com", "012345", Duration.ofMinutes(10)))
                .isInstanceOf(MailSendException.class);
    }
}
