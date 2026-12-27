package com.back.domain.auth.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

import com.back.domain.auth.mail.EmailSender;
import com.back.domain.auth.repository.PasswordResetTokenRepository;
import com.back.domain.auth.repository.RefreshTokenRepository;
import com.back.domain.user.repository.UserRepository;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.autoconfigure.context.PropertyPlaceholderAutoConfiguration;
import org.springframework.boot.test.context.ConfigDataApplicationContextInitializer;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.security.crypto.password.PasswordEncoder;

/** 메일 링크에 넣을 프론트 주소. 프로필마다 실제 설정 파일(application-*.yml)을 읽어 확인한다. */
class PasswordResetFrontendUrlTest {

    @Test
    @DisplayName("운영에서 FRONTEND_URL 을 빠뜨리면 앱이 켜지지 않는다")
    void missingInProd() {
        runner("prod")
                .run(context -> assertThat(context).getFailure().rootCause().hasMessageContaining("FRONTEND_URL"));
    }

    @ParameterizedTest
    @ValueSource(strings = {"", " ", "example.com", "ftp://example.com", "https://", "https:///path", "https://:3000"})
    @DisplayName("운영에서 FRONTEND_URL 이 비었거나, http 주소가 아니거나, 호스트가 없어도 앱이 켜지지 않는다")
    void invalidInProd(String url) {
        runner("prod")
                .withPropertyValues("FRONTEND_URL=" + url)
                .run(context -> assertThat(context).getFailure().rootCause().hasMessageContaining("app.frontend-url"));
    }

    @Test
    @DisplayName("운영에서 FRONTEND_URL 을 넣으면 켜진다")
    void presentInProd() {
        runner("prod")
                .withPropertyValues("FRONTEND_URL=https://example.com")
                .run(context -> assertThat(context).hasNotFailed());
    }

    @ParameterizedTest
    @ValueSource(strings = {"local", "test"})
    @DisplayName("운영이 아니면 넣지 않아도 켜진다")
    void optionalOutsideProd(String profile) {
        runner(profile).run(context -> assertThat(context).hasNotFailed());
    }

    private ApplicationContextRunner runner(String profile) {
        return new ApplicationContextRunner()
                .withPropertyValues("spring.profiles.active=" + profile)
                .withInitializer(new ConfigDataApplicationContextInitializer())
                // 실제 앱처럼, 값을 찾지 못한 ${...} 를 오류로 본다.
                .withConfiguration(AutoConfigurations.of(PropertyPlaceholderAutoConfiguration.class))
                .withBean(UserRepository.class, () -> mock(UserRepository.class))
                .withBean(PasswordResetTokenRepository.class, () -> mock(PasswordResetTokenRepository.class))
                .withBean(RefreshTokenRepository.class, () -> mock(RefreshTokenRepository.class))
                .withBean(EmailSender.class, () -> mock(EmailSender.class))
                .withBean(MailSendLimiter.class, () -> mock(MailSendLimiter.class))
                .withBean(PasswordEncoder.class, () -> mock(PasswordEncoder.class))
                .withUserConfiguration(PasswordResetService.class);
    }
}
