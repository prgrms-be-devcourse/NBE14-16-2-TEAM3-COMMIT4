package com.back.domain.auth.mail;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class LoggingEmailSenderTest {

    @Test
    @DisplayName("배포 로그에는 이메일 앞 두 글자만 남긴다")
    void maskEmail() {
        assertThat(LoggingEmailSender.maskEmail("jiwon@example.com")).isEqualTo("ji***@example.com");
        assertThat(LoggingEmailSender.maskEmail("j@example.com")).isEqualTo("j***@example.com");
        assertThat(LoggingEmailSender.maskEmail("not-an-email")).isEqualTo("***");
    }
}
