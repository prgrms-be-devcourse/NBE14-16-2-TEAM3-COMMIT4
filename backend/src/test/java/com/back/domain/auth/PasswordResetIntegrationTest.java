package com.back.domain.auth;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.back.domain.auth.controller.RefreshTokenCookie;
import com.back.domain.auth.mail.EmailSender;
import com.back.domain.user.entity.User;
import com.back.domain.user.repository.UserRepository;
import com.back.support.IntegrationTest;
import jakarta.servlet.http.Cookie;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.http.MediaType;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.RequestBuilder;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.util.UriComponentsBuilder;

/** 비밀번호 재설정 메일 보내기와 새 비밀번호 정하기 (명세 1-8, 1-9). Redis 는 테스트끼리 함께 쓰므로 테스트마다 다른 이메일을 쓴다. */
@IntegrationTest
@AutoConfigureMockMvc
@Transactional
@Import(PasswordResetIntegrationTest.MailConfig.class)
class PasswordResetIntegrationTest {

    private static final AtomicInteger SEQUENCE = new AtomicInteger();
    private static final String PASSWORD = "Abcd123!";
    private static final String NEW_PASSWORD = "Newpw123!";

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private RecordingEmailSender emailSender;

    @Autowired
    private UserRepository userRepository;

    @Autowired
    private PasswordEncoder passwordEncoder;

    private String email;

    @BeforeEach
    void setUp() {
        email = "reset" + SEQUENCE.incrementAndGet() + "-" + System.nanoTime() + "@example.com";
        userRepository.save(User.withPassword(email, "지원", passwordEncoder.encode(PASSWORD)));
    }

    @Test
    @DisplayName("가입한 이메일이면 204, 프론트의 재설정 주소에 토큰을 붙인 링크를 보낸다")
    void sendLink() throws Exception {
        mockMvc.perform(sendLink(email)).andExpect(status().isNoContent());

        String link = emailSender.lastLink(email);
        assertThat(link).startsWith("http://localhost:3000/password-reset?token=");
        assertThat(tokenOf(link)).hasSize(43);
    }

    @Test
    @DisplayName("이메일은 앞뒤 공백과 대소문자를 가리지 않는다")
    void sendLinkWithDifferentCase() throws Exception {
        mockMvc.perform(sendLink(email.toUpperCase(Locale.ROOT))).andExpect(status().isNoContent());
        assertThat(emailSender.lastLink(email)).isNotNull();
    }

    @Test
    @DisplayName("가입하지 않은 이메일이면 404 EMAIL_NOT_FOUND")
    void unknownEmail() throws Exception {
        mockMvc.perform(sendLink("nobody-" + System.nanoTime() + "@example.com"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.error.code").value("EMAIL_NOT_FOUND"));
    }

    @Test
    @DisplayName("소셜로 가입한 계정이면 409 SOCIAL_ACCOUNT")
    void socialAccount() throws Exception {
        String socialEmail = "social-" + System.nanoTime() + "@example.com";
        userRepository.save(User.social(socialEmail, "소셜"));

        mockMvc.perform(sendLink(socialEmail))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.error.code").value("SOCIAL_ACCOUNT"));
        assertThat(emailSender.lastLink(socialEmail)).isNull();
    }

    @Test
    @DisplayName("1분 안에 다시 보내면 429 TOO_MANY_REQUESTS")
    void resendTooSoon() throws Exception {
        mockMvc.perform(sendLink(email)).andExpect(status().isNoContent());
        mockMvc.perform(sendLink(email))
                .andExpect(status().isTooManyRequests())
                .andExpect(jsonPath("$.error.code").value("TOO_MANY_REQUESTS"));
    }

    @Test
    @DisplayName("메일을 보내지 못하면 500 이고, 대기가 걸리지 않아 바로 다시 받을 수 있다")
    void mailFailureClearsCooldown() throws Exception {
        emailSender.failFor(email);
        mockMvc.perform(sendLink(email))
                .andExpect(status().isInternalServerError())
                .andExpect(jsonPath("$.error.code").value("INTERNAL_ERROR"));

        emailSender.stopFailing(email);
        mockMvc.perform(sendLink(email)).andExpect(status().isNoContent());
        assertThat(emailSender.lastLink(email)).isNotNull();
    }

    @Test
    @DisplayName("이메일 형식이 아니면 400 VALIDATION_FAILED")
    void invalidEmail() throws Exception {
        mockMvc.perform(sendLink("not-an-email"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.code").value("VALIDATION_FAILED"))
                .andExpect(jsonPath("$.error.fieldErrors[0].field").value("email"));
    }

    @Test
    @DisplayName("링크의 토큰으로 새 비밀번호를 정하면 204, 새 비밀번호로만 로그인되고 다른 기기의 로그인은 풀린다")
    void confirm() throws Exception {
        Cookie otherDevice = loginCookie(PASSWORD);
        String token = requestToken();

        mockMvc.perform(confirm(token, NEW_PASSWORD, NEW_PASSWORD)).andExpect(status().isNoContent());

        mockMvc.perform(login(PASSWORD))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.error.code").value("INVALID_CREDENTIALS"));
        mockMvc.perform(login(NEW_PASSWORD)).andExpect(status().isOk());
        mockMvc.perform(post("/api/v1/auth/token/refresh").cookie(otherDevice))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.error.code").value("INVALID_REFRESH_TOKEN"));
    }

    @Test
    @DisplayName("같은 링크는 한 번만 쓸 수 있다. 두 번째는 400 INVALID_RESET_TOKEN")
    void tokenIsSingleUse() throws Exception {
        String token = requestToken();
        mockMvc.perform(confirm(token, NEW_PASSWORD, NEW_PASSWORD)).andExpect(status().isNoContent());

        mockMvc.perform(confirm(token, "Other123!", "Other123!"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.code").value("INVALID_RESET_TOKEN"));
        mockMvc.perform(login(NEW_PASSWORD)).andExpect(status().isOk());
    }

    @Test
    @DisplayName("새 비밀번호와 확인이 다르면 400 PASSWORD_MISMATCH, 링크는 쓰지 않아 다시 해 볼 수 있다")
    void passwordMismatch() throws Exception {
        String token = requestToken();

        mockMvc.perform(confirm(token, NEW_PASSWORD, "Newpw123?"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.code").value("PASSWORD_MISMATCH"));
        mockMvc.perform(confirm(token, NEW_PASSWORD, NEW_PASSWORD)).andExpect(status().isNoContent());
    }

    @Test
    @DisplayName("없는 토큰, 빈 토큰, 너무 긴 토큰은 400 INVALID_RESET_TOKEN")
    void invalidToken() throws Exception {
        for (String token : new String[] {"no-such-token", "", "a".repeat(500)}) {
            mockMvc.perform(confirm(token, NEW_PASSWORD, NEW_PASSWORD))
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.error.code").value("INVALID_RESET_TOKEN"));
        }
        mockMvc.perform(post("/api/v1/auth/password-reset/confirm")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"newPassword": "%s", "newPasswordConfirm": "%s"}
                                """.formatted(NEW_PASSWORD, NEW_PASSWORD)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.code").value("INVALID_RESET_TOKEN"));
    }

    @Test
    @DisplayName("새 비밀번호가 가입 규칙에 맞지 않으면 400 VALIDATION_FAILED, 링크는 그대로 쓸 수 있다")
    void weakPassword() throws Exception {
        String token = requestToken();

        mockMvc.perform(confirm(token, "abcd1234", "abcd1234"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.code").value("VALIDATION_FAILED"))
                .andExpect(jsonPath("$.error.fieldErrors[0].field").value("newPassword"));
        mockMvc.perform(confirm(token, NEW_PASSWORD, NEW_PASSWORD)).andExpect(status().isNoContent());
    }

    @Test
    @DisplayName("72바이트가 넘는 새 비밀번호는 400 VALIDATION_FAILED")
    void passwordTooManyBytes() throws Exception {
        String token = requestToken();
        String longPassword = "Aa1!" + "가".repeat(23); // 4 + 69 = 73바이트, 27자

        mockMvc.perform(confirm(token, longPassword, longPassword))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.fieldErrors[0].field").value("newPassword"));
    }

    @Test
    @DisplayName("로그인하지 않아도 부를 수 있다")
    void publicPaths() throws Exception {
        // 다른 테스트들이 Authorization 헤더 없이 부르고 있으므로, 잘못된 토큰을 붙여도 401 이 아닌지만 본다.
        mockMvc.perform(sendLink(email).header("Authorization", "Bearer junk")).andExpect(status().isNoContent());
    }

    private String requestToken() throws Exception {
        mockMvc.perform(sendLink(email)).andExpect(status().isNoContent());
        return tokenOf(emailSender.lastLink(email));
    }

    private Cookie loginCookie(String password) throws Exception {
        MvcResult result =
                mockMvc.perform(login(password)).andExpect(status().isOk()).andReturn();
        return result.getResponse().getCookie(RefreshTokenCookie.NAME);
    }

    private static String tokenOf(String link) {
        return UriComponentsBuilder.fromUriString(link).build().getQueryParams().getFirst("token");
    }

    private MockHttpServletRequestBuilder sendLink(String email) {
        return post("/api/v1/auth/password-reset")
                .contentType(MediaType.APPLICATION_JSON)
                .content("""
                        {"email": "%s"}
                        """.formatted(email));
    }

    private static RequestBuilder confirm(String token, String newPassword, String newPasswordConfirm) {
        return post("/api/v1/auth/password-reset/confirm")
                .contentType(MediaType.APPLICATION_JSON)
                .content("""
                        {"token": "%s", "newPassword": "%s", "newPasswordConfirm": "%s"}
                        """.formatted(token, newPassword, newPasswordConfirm));
    }

    private RequestBuilder login(String password) {
        return post("/api/v1/auth/login")
                .contentType(MediaType.APPLICATION_JSON)
                .content("""
                        {"email": "%s", "password": "%s"}
                        """.formatted(email, password));
    }

    /** 보낸 링크를 이메일별로 기억한다. 실제 메일 대신 쓴다. */
    static class RecordingEmailSender implements EmailSender {

        private final Map<String, String> links = new ConcurrentHashMap<>();
        private final Set<String> failing = ConcurrentHashMap.newKeySet();

        @Override
        public void sendSignupCode(String email, String code) {
            // 재설정 테스트에서는 쓰지 않는다.
        }

        @Override
        public void sendPasswordResetLink(String email, String link) {
            if (failing.contains(email)) {
                throw new IllegalStateException("메일 발송 실패 (테스트)");
            }
            links.put(email, link);
        }

        void failFor(String email) {
            failing.add(email);
        }

        void stopFailing(String email) {
            failing.remove(email);
        }

        String lastLink(String email) {
            return links.get(email);
        }
    }

    @TestConfiguration
    static class MailConfig {

        @Bean
        @Primary
        RecordingEmailSender passwordResetRecordingEmailSender() {
            return new RecordingEmailSender();
        }
    }
}
