package com.back.domain.ai.controller;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.back.domain.ai.entity.AiCall;
import com.back.domain.ai.entity.AiCallLog;
import com.back.domain.ai.entity.AiCallType;
import com.back.domain.ai.repository.AiCallLogRepository;
import com.back.global.security.JwtProvider;
import com.back.support.IntegrationTest;
import com.back.support.PostingFixture;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.HttpHeaders;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Transactional;

@IntegrationTest
@AutoConfigureMockMvc
@Transactional
class AiUsageControllerTest {
    private static final ZoneId SEOUL = ZoneId.of("Asia/Seoul");

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private JwtProvider jwtProvider;

    @Autowired
    private AiCallLogRepository aiCallLogRepository;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Test
    @DisplayName("오늘 횟수에 넣은 호출만 세고, 다시 차는 시각은 다음 한국 시간 0시다")
    void today() throws Exception {
        Long userId = PostingFixture.insertUser(jdbcTemplate, "ai-usage@example.com");
        Long otherId = PostingFixture.insertUser(jdbcTemplate, "ai-usage-other@example.com");
        LocalDateTime midnight = LocalDate.now(SEOUL).atStartOfDay();
        save(userId, AiCallType.ANALYSIS, midnight, true);
        save(userId, AiCallType.ANALYSIS, midnight, false);
        save(userId, AiCallType.ANALYSIS, midnight.minusSeconds(1), true);
        save(otherId, AiCallType.ANALYSIS, midnight, true);
        for (int i = 0; i < 4; i++) {
            save(userId, AiCallType.BASE_REVIEW, midnight, true);
        }

        mockMvc.perform(get("/api/v1/ai-usage")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + jwtProvider.createAccessToken(userId)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.length()").value(2))
                .andExpect(jsonPath("$.data.ANALYSIS.usageType").value("ANALYSIS"))
                .andExpect(jsonPath("$.data.ANALYSIS.limit").value(5))
                .andExpect(jsonPath("$.data.ANALYSIS.used").value(1))
                .andExpect(jsonPath("$.data.ANALYSIS.remaining").value(4))
                .andExpect(jsonPath("$.data.ANALYSIS.resetAt")
                        .value(LocalDate.now(SEOUL).plusDays(1) + "T00:00:00+09:00"))
                .andExpect(jsonPath("$.data.BASE_REVIEW.limit").value(3))
                .andExpect(jsonPath("$.data.BASE_REVIEW.used").value(4))
                .andExpect(jsonPath("$.data.BASE_REVIEW.remaining").value(0));
    }

    @Test
    @DisplayName("로그인하지 않으면 401")
    void loginRequired() throws Exception {
        mockMvc.perform(get("/api/v1/ai-usage")).andExpect(status().isUnauthorized());
    }

    private void save(Long userId, AiCallType callType, LocalDateTime startedAt, boolean counted) {
        aiCallLogRepository.saveAndFlush(AiCallLog.success(
                new AiCall(userId, callType, null, null, "test-model", startedAt, startedAt), counted, null, null));
    }
}
