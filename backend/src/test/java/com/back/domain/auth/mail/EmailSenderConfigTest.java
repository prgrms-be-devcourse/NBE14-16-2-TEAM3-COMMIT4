package com.back.domain.auth.mail;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.net.InetAddress;
import java.net.ServerSocket;
import java.time.Duration;
import java.time.Instant;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.autoconfigure.context.PropertyPlaceholderAutoConfiguration;
import org.springframework.boot.mail.autoconfigure.MailSenderAutoConfiguration;
import org.springframework.boot.test.context.ConfigDataApplicationContextInitializer;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.mail.MailException;

/** 환경마다 메일을 어떻게 보내는지. 프로필마다 실제 설정 파일(application-*.yml)을 읽어 확인한다. */
class EmailSenderConfigTest {

    @ParameterizedTest
    @ValueSource(strings = {"local", "test"})
    @DisplayName("메일 계정이 없으면 개발과 테스트에서는 로그로 대신한다")
    void loggingWithoutAccount(String profile) {
        runner(profile, "MAIL_USERNAME=", "MAIL_PASSWORD=")
                .run(context -> assertThat(context.getBean(EmailSender.class)).isInstanceOf(LoggingEmailSender.class));
    }

    @ParameterizedTest
    @ValueSource(strings = {"local", "prod"})
    @DisplayName("메일 계정이 있으면 개발과 운영에서는 실제로 보낸다")
    void smtpWithAccount(String profile) {
        runner(profile, "MAIL_USERNAME=team@example.com", "MAIL_PASSWORD=secret")
                .run(context -> assertThat(context.getBean(EmailSender.class)).isInstanceOf(SmtpEmailSender.class));
    }

    @Test
    @DisplayName("테스트에서는 환경변수에 메일 계정이 있어도 실제로 보내지 않는다")
    void neverSmtpInTest() {
        runner("test", "MAIL_USERNAME=team@example.com", "MAIL_PASSWORD=secret")
                .run(context -> assertThat(context.getBean(EmailSender.class)).isInstanceOf(LoggingEmailSender.class));
    }

    @Test
    @DisplayName("운영에서 메일 계정을 빠뜨리면 앱이 켜지지 않는다")
    void missingInProd() {
        runner("prod").run(context -> assertThat(context).hasFailed());
        runner("prod", "MAIL_USERNAME=team@example.com", "MAIL_PASSWORD=")
                .run(context -> assertThat(context).getFailure().rootCause().hasMessageContaining("MAIL_PASSWORD"));
    }

    @Test
    @DisplayName("메일 서버가 연결만 받고 답하지 않으면 끝없이 기다리지 않고 실패한다")
    void timeout() throws Exception {
        try (ServerSocket silent = new ServerSocket(0, 1, InetAddress.getLoopbackAddress())) {
            runner("local", "MAIL_USERNAME=team@example.com", "MAIL_PASSWORD=secret")
                    .withPropertyValues(
                            "spring.mail.host=" + silent.getInetAddress().getHostAddress(),
                            "spring.mail.port=" + silent.getLocalPort())
                    .run(context -> {
                        EmailSender sender = context.getBean(EmailSender.class);
                        Instant start = Instant.now();
                        assertThatThrownBy(() ->
                                        sender.sendSignupCode("jiwon@example.com", "012345", Duration.ofMinutes(10)))
                                .isInstanceOf(MailException.class);
                        assertThat(Duration.between(start, Instant.now())).isLessThan(Duration.ofSeconds(10));
                    });
        }
    }

    private ApplicationContextRunner runner(String profile, String... properties) {
        return new ApplicationContextRunner()
                .withPropertyValues("spring.profiles.active=" + profile)
                .withPropertyValues(properties)
                .withInitializer(new ConfigDataApplicationContextInitializer())
                // 실제 앱처럼, 값을 찾지 못한 ${...} 를 오류로 본다.
                .withConfiguration(AutoConfigurations.of(
                        PropertyPlaceholderAutoConfiguration.class, MailSenderAutoConfiguration.class))
                .withUserConfiguration(EmailSenderConfig.class);
    }
}
