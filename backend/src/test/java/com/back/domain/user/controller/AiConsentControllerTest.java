package com.back.domain.user.controller;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.back.domain.document.support.DocumentFixture;
import com.back.domain.user.repository.UserRepository;
import com.back.domain.user.service.AiConsentService;
import com.back.global.security.LoginUser;
import com.back.support.IntegrationTest;
import java.time.Clock;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.transaction.support.TransactionTemplate;

/** 외부 AI 처리 동의 (명세 4-4). 동의한 뒤 검토가 되는지는 DocumentAiReviewTest 가 본다. */
@IntegrationTest
@AutoConfigureMockMvc
class AiConsentControllerTest {

    private static final String URL = "/api/v1/users/me/ai-consent";
    private static final ZoneId SEOUL = ZoneId.of("Asia/Seoul");

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private UserRepository userRepository;

    @Autowired
    private TransactionTemplate transaction;

    private DocumentFixture fixture;
    private Long userId;

    @BeforeEach
    void setUp(@Value("${app.storage.path}") String folder) throws Exception {
        fixture = new DocumentFixture(jdbc, folder);
        userId = fixture.createUser();
    }

    @AfterEach
    void tearDown() throws Exception {
        fixture.clean();
    }

    @Test
    @DisplayName("로그인하지 않으면 401, 탈퇴한 회원의 토큰이면 INVALID_TOKEN 이다")
    void unauthorized() throws Exception {
        mockMvc.perform(post(URL))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.error.code").value("LOGIN_REQUIRED"));
        perform(Long.MAX_VALUE, post(URL))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.error.code").value("INVALID_TOKEN"));
        assertThat(consentAt()).isNull();
    }

    @Test
    @DisplayName("처음 동의하면 204 이고 한국 시간으로 시각을 남기며, 다시 동의해도 처음 시각 그대로다")
    void consent() throws Exception {
        LocalDateTime before = LocalDateTime.now(SEOUL).minusSeconds(1);

        perform(userId, post(URL))
                .andExpect(status().isNoContent())
                .andExpect(content().string(""));

        LocalDateTime first = consentAt();
        assertThat(first).isBetween(before, LocalDateTime.now(SEOUL).plusSeconds(1));
        perform(userId, get("/api/v1/users/me"))
                .andExpect(jsonPath("$.data.aiConsented").value(true));

        perform(userId, post(URL)).andExpect(status().isNoContent());
        assertThat(consentAt()).isEqualTo(first);
    }

    @Test
    @DisplayName("동시에 동의하면 늦은 쪽은 앞 요청이 끝나기를 기다렸다가 앞 시각을 그대로 둔다")
    void consentTogether() throws Exception {
        LocalDateTime first = LocalDateTime.of(2026, 12, 24, 10, 0);
        CountDownLatch reading = new CountDownLatch(1);
        UserRepository signaling = mock(UserRepository.class);
        when(signaling.findWithLockById(userId)).thenAnswer(call -> {
            reading.countDown();
            return userRepository.findWithLockById(userId);
        });
        AiConsentService late = new AiConsentService(
                signaling, Clock.fixed(first.plusHours(1).atZone(SEOUL).toInstant(), SEOUL));

        CompletableFuture<Void> second = transaction.execute(status -> {
            jdbc.update("update users set ai_consent_at = ? where id = ?", first, userId);
            // 앞 요청이 아직 커밋하지 않았다. 늦은 요청은 이 회원 행에서 기다리게 된다
            CompletableFuture<Void> waiting =
                    CompletableFuture.runAsync(() -> transaction.executeWithoutResult(inner -> late.consent(userId)));
            await(reading);
            assertThat(waiting).isNotDone();
            return waiting;
        });
        second.orTimeout(20, TimeUnit.SECONDS).join();

        assertThat(consentAt()).isEqualTo(first);
    }

    private static void await(CountDownLatch latch) {
        try {
            assertThat(latch.await(20, TimeUnit.SECONDS)).isTrue();
        } catch (InterruptedException e) {
            throw new IllegalStateException(e);
        }
    }

    private LocalDateTime consentAt() {
        return jdbc.queryForObject("select ai_consent_at from users where id = ?", LocalDateTime.class, userId);
    }

    private ResultActions perform(Long user, MockHttpServletRequestBuilder request) throws Exception {
        return mockMvc.perform(request.with(authentication(
                UsernamePasswordAuthenticationToken.authenticated(new LoginUser(user), null, List.of()))));
    }
}
