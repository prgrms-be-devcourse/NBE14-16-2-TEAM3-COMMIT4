package com.back.domain.auth;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.back.domain.auth.config.MailLimitProperties;
import com.back.domain.auth.support.MailLimits;
import com.back.domain.auth.support.RecordingEmailSender;
import com.back.domain.auth.support.RecordingMailConfig;
import com.back.domain.user.entity.User;
import com.back.domain.user.repository.UserRepository;
import com.back.support.IntegrationTest;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.transaction.annotation.Transactional;

/** 인증 메일 횟수 제한이 가입 코드(명세 1-1)와 비밀번호 재설정(명세 1-8)에 실제 설정값으로 걸리는지. */
@IntegrationTest
@AutoConfigureMockMvc
@Transactional
@Import(RecordingMailConfig.class)
class MailLimitIntegrationTest {

    private static final String SIGNUP = "/api/v1/auth/email-codes";
    private static final String RESET = "/api/v1/auth/password-reset";
    private static final String IP = "198.51.100.7";

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private RecordingEmailSender emailSender;

    @Autowired
    private UserRepository userRepository;

    @Autowired
    private StringRedisTemplate redis;

    @Autowired
    private MailLimitProperties limits;

    private String email;

    @BeforeEach
    void setUp() {
        MailLimits.clear(redis);
        email = "limit-" + System.nanoTime() + "@example.com";
    }

    @AfterEach
    void tearDown() {
        MailLimits.clear(redis);
    }

    @Test
    @DisplayName("이메일을 바꿔 가며 불러도 한 IP 의 상한을 넘으면 429, 메일이 나가지 않는다. 프록시 설정이 없으면 X-Forwarded-For 는 보지 않는다")
    void changingEmailOrHeaderDoesNotHelp() throws Exception {
        fillIp();

        mockMvc.perform(request(SIGNUP, email, IP).header("X-Forwarded-For", "192.0.2.55"))
                .andExpect(status().isTooManyRequests())
                .andExpect(jsonPath("$.error.code").value("MAIL_LIMIT_EXCEEDED"));
        assertThat(emailSender.lastCode(email)).isNull();
        mockMvc.perform(request(SIGNUP, email, "198.51.100.8")).andExpect(status().isNoContent());
    }

    @Test
    @DisplayName("상한이라 다시 못 보내도 전에 받은 코드로 가입할 수 있고, 1분 대기가 새로 걸리지 않는다")
    void previousCodeSurvives() throws Exception {
        mockMvc.perform(request(SIGNUP, email, IP)).andExpect(status().isNoContent());
        String code = emailSender.lastCode(email);
        redis.delete("auth:email-code-cooldown:" + email);
        fillIp();

        for (int i = 0; i < 2; i++) {
            mockMvc.perform(request(SIGNUP, email, IP))
                    .andExpect(status().isTooManyRequests())
                    .andExpect(jsonPath("$.error.code").value("MAIL_LIMIT_EXCEEDED"));
        }
        mockMvc.perform(post("/api/v1/auth/signup")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"email": "%s", "emailCode": "%s", "nickname": "지원", "password": "Abcd123!",
                                 "passwordConfirm": "Abcd123!",
                                 "agreements": {"service": true, "privacy": true, "recommendNotification": false}}
                                """.formatted(email, code)))
                .andExpect(status().isCreated());
    }

    @Test
    @DisplayName("비밀번호 재설정도 같은 IP 상한에 걸린다")
    void passwordResetIsLimited() throws Exception {
        userRepository.save(User.withPassword(email, "지원", "{noop}Abcd123!"));
        fillIp();

        mockMvc.perform(request(RESET, email, IP))
                .andExpect(status().isTooManyRequests())
                .andExpect(jsonPath("$.error.code").value("MAIL_LIMIT_EXCEEDED"));
        assertThat(emailSender.lastLink(email)).isNull();
        mockMvc.perform(request(RESET, email, "198.51.100.8")).andExpect(status().isNoContent());
    }

    @Test
    @DisplayName("서버 전체에서 가입 몫을 다 쓰면 가입 코드만 막히고 비밀번호 재설정 메일은 나간다")
    void signupShareIsUsedUp() throws Exception {
        userRepository.save(User.withPassword(email, "지원", "{noop}Abcd123!"));
        for (int i = 0; i < limits.signup(); i++) {
            redis.opsForZSet().add("auth:mail-limit:total", "mail" + i, System.currentTimeMillis());
        }

        mockMvc.perform(request(SIGNUP, "new-" + email, IP))
                .andExpect(status().isTooManyRequests())
                .andExpect(jsonPath("$.error.code").value("MAIL_LIMIT_EXCEEDED"));
        mockMvc.perform(request(RESET, email, IP)).andExpect(status().isNoContent());
        assertThat(emailSender.lastLink(email)).isNotNull();
    }

    /** 이메일을 바꿔 가며 이 IP 의 남은 횟수를 다 쓴다. */
    private void fillIp() throws Exception {
        Long used = redis.opsForZSet().zCard("auth:mail-limit:ip:" + IP);
        for (long i = used; i < limits.perIp(); i++) {
            mockMvc.perform(request(SIGNUP, "fill" + i + "-" + email, IP)).andExpect(status().isNoContent());
        }
    }

    private static MockHttpServletRequestBuilder request(String path, String email, String ip) {
        return post(path)
                .with(request -> {
                    request.setRemoteAddr(ip);
                    return request;
                })
                .contentType(MediaType.APPLICATION_JSON)
                .content("""
                        {"email": "%s"}
                        """.formatted(email));
    }
}
