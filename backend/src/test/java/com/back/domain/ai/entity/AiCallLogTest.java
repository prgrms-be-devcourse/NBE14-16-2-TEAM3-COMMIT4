package com.back.domain.ai.entity;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.back.domain.ai.repository.AiCallLogRepository;
import com.back.support.IntegrationTest;
import com.back.support.PostingFixture;
import jakarta.persistence.EntityManager;
import java.time.LocalDateTime;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;

/** AI 호출 기록 엔티티가 실제 MySQL 의 ai_call_logs 테이블, 규칙과 맞는지 확인한다. */
@IntegrationTest
@Transactional
class AiCallLogTest {

    private static final LocalDateTime STARTED_AT = LocalDateTime.of(2026, 12, 23, 9, 0);

    @Autowired
    private AiCallLogRepository aiCallLogRepository;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private EntityManager em;

    private Long userId;
    private Long postingId;

    @BeforeEach
    void setUp() {
        userId = PostingFixture.insertUser(jdbcTemplate, "ai-log@example.com");
        postingId = PostingFixture.posting(em).getId();
    }

    @Test
    @DisplayName("성공한 호출을 저장하고 다시 읽는다")
    void saveAndReadSuccess() {
        AiCallLog saved = aiCallLogRepository.save(AiCallLog.success(call(AiCallType.ANALYSIS), true, 1200, 300));
        em.flush();
        em.clear();

        AiCallLog found = aiCallLogRepository.findById(saved.getId()).orElseThrow();
        assertThat(found.getUserId()).isEqualTo(userId);
        assertThat(found.getCallType()).isEqualTo(AiCallType.ANALYSIS);
        assertThat(found.getDocumentVersionId()).isNull();
        assertThat(found.getPostingId()).isEqualTo(postingId);
        assertThat(found.getResult()).isEqualTo(AiCallResult.SUCCESS);
        assertThat(found.isCounted()).isTrue();
        assertThat(found.getErrorCode()).isNull();
        assertThat(found.getModel()).isEqualTo("test-model");
        assertThat(found.getInputTokens()).isEqualTo(1200);
        assertThat(found.getOutputTokens()).isEqualTo(300);
        assertThat(found.getStartedAt()).isEqualTo(STARTED_AT);
        assertThat(found.getFinishedAt()).isEqualTo(STARTED_AT.plusSeconds(5));
    }

    @Test
    @DisplayName("실패한 호출은 까닭과 토큰 수가 남고 사용 횟수에 들어가지 않는다")
    void saveAndReadFailed() {
        AiCallLog saved =
                aiCallLogRepository.save(AiCallLog.failed(call(AiCallType.ANALYSIS), "INVALID_RESPONSE", 1200, 5));
        em.flush();
        em.clear();

        AiCallLog found = aiCallLogRepository.findById(saved.getId()).orElseThrow();
        assertThat(found.getResult()).isEqualTo(AiCallResult.FAILED);
        assertThat(found.isCounted()).isFalse();
        assertThat(found.getErrorCode()).isEqualTo("INVALID_RESPONSE");
        assertThat(found.getInputTokens()).isEqualTo(1200);
        assertThat(found.getOutputTokens()).isEqualTo(5);
    }

    @Test
    @DisplayName("공고 요건 정리는 사용 횟수에 넣을 수 없다")
    void requirementCannotBeCounted() {
        aiCallLogRepository.saveAndFlush(AiCallLog.success(call(AiCallType.REQUIREMENT), false, 10, 10));

        assertThatThrownBy(() -> AiCallLog.success(call(AiCallType.REQUIREMENT), true, 10, 10))
                .isInstanceOf(IllegalArgumentException.class);
    }

    private AiCall call(AiCallType callType) {
        return new AiCall(userId, callType, null, postingId, "test-model", STARTED_AT, STARTED_AT.plusSeconds(5));
    }
}
