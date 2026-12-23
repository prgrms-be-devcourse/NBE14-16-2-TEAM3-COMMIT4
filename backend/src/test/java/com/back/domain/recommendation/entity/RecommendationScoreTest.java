package com.back.domain.recommendation.entity;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.back.domain.document.entity.DocType;
import com.back.domain.posting.entity.JobPosting;
import com.back.domain.posting.entity.PostingRequirement;
import com.back.domain.recommendation.repository.RecommendationMatchRepository;
import com.back.domain.recommendation.repository.RecommendationScoreRepository;
import com.back.support.IntegrationTest;
import com.back.support.PostingFixture;
import jakarta.persistence.EntityManager;
import java.math.BigDecimal;
import java.time.LocalDateTime;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;

/** 추천 점수 엔티티가 실제 MySQL 의 테이블과 맞는지 확인한다. */
@IntegrationTest
@Transactional
class RecommendationScoreTest {

    private static final LocalDateTime CALCULATED_AT = LocalDateTime.of(2026, 12, 23, 9, 0);

    @Autowired
    private RecommendationScoreRepository scoreRepository;

    @Autowired
    private RecommendationMatchRepository matchRepository;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private EntityManager em;

    private Long userId;
    private JobPosting posting;
    private RecommendationScoreId scoreId;

    @BeforeEach
    void setUp() {
        userId = PostingFixture.insertUser(jdbcTemplate, "score@example.com");
        posting = PostingFixture.posting(em);
        scoreId = new RecommendationScoreId(userId, posting.getId());
    }

    @Test
    @DisplayName("점수와 요건별 결과를 저장하고 기본 키로 다시 읽는다")
    void saveAndRead() {
        RecommendationScore score = scoreRepository.save(score());
        PostingRequirement requirement = PostingFixture.requirement(em, posting);
        matchRepository.save(new RecommendationMatch(score, requirement, true, DocType.RESUME));
        em.flush();
        em.clear();

        RecommendationScore found = scoreRepository.findById(scoreId).orElseThrow();
        assertThat(found.getPosting().getId()).isEqualTo(posting.getId());
        assertThat(found.getRequiredScore()).isEqualByComparingTo("45.50");
        assertThat(found.getPreferredScore()).isEqualByComparingTo("20.25");
        assertThat(found.getTalentScore()).isEqualByComparingTo("10");
        assertThat(found.getTotalScore()).isEqualByComparingTo("75.75");
        assertThat(found.isRecommended()).isTrue();
        assertThat(found.getCalculatedAt()).isEqualTo(CALCULATED_AT);
        assertThat(found.getNotifiedAt()).isNull();
        RecommendationMatch match = matchRepository
                .findById(new RecommendationMatchId(userId, posting.getId(), requirement.getId()))
                .orElseThrow();
        assertThat(match.isMatched()).isTrue();
        assertThat(match.getFoundInDocType()).isEqualTo(DocType.RESUME);
    }

    @Test
    @DisplayName("점수를 다시 계산해도 알림을 보낸 시각은 남는다")
    void recalculateKeepsNotifiedAt() {
        scoreRepository.saveAndFlush(score());
        jdbcTemplate.update("update recommendation_scores set notified_at = '2026-12-23 10:00:00'");
        em.clear();

        LocalDateTime later = CALCULATED_AT.plusDays(1);
        BigDecimal zero = BigDecimal.ZERO;
        scoreRepository.findById(scoreId).orElseThrow().recalculate(zero, zero, zero, zero, false, later);
        em.flush();
        em.clear();

        RecommendationScore found = scoreRepository.findById(scoreId).orElseThrow();
        assertThat(found.getTotalScore()).isEqualByComparingTo("0");
        assertThat(found.isRecommended()).isFalse();
        assertThat(found.getCalculatedAt()).isEqualTo(later);
        assertThat(found.getNotifiedAt()).isEqualTo(LocalDateTime.of(2026, 12, 23, 10, 0));
    }

    @Test
    @DisplayName("이미 있는 점수를 새로 만들어 저장하면 덮어쓰지 않고 막는다")
    void savingNewScoreDoesNotOverwrite() {
        scoreRepository.saveAndFlush(score());
        jdbcTemplate.update("update recommendation_scores set notified_at = '2026-12-23 10:00:00'");
        em.clear();
        posting = em.find(JobPosting.class, posting.getId());

        assertThatThrownBy(() -> scoreRepository.saveAndFlush(score()))
                .isInstanceOf(DataIntegrityViolationException.class);

        assertThat(jdbcTemplate.queryForObject("select notified_at from recommendation_scores", LocalDateTime.class))
                .isEqualTo(LocalDateTime.of(2026, 12, 23, 10, 0));
    }

    @Test
    @DisplayName("기타(ETC) 문서에서 찾았다고 저장할 수 없다")
    void etcIsRejected() {
        RecommendationScore score = scoreRepository.save(score());
        PostingRequirement requirement = PostingFixture.requirement(em, posting);

        assertThatThrownBy(() ->
                        matchRepository.saveAndFlush(new RecommendationMatch(score, requirement, true, DocType.ETC)))
                .isInstanceOf(DataIntegrityViolationException.class);
    }

    @Test
    @DisplayName("다른 공고의 요건은 이을 수 없다")
    void requirementOfOtherPostingIsRejected() {
        RecommendationScore score = scoreRepository.save(score());
        JobPosting other = PostingFixture.posting(em, "https://example.com/jobs/2");
        PostingRequirement requirement = PostingFixture.requirement(em, other);

        assertThatThrownBy(() -> new RecommendationMatch(score, requirement, true, null))
                .isInstanceOf(IllegalArgumentException.class);
    }

    private RecommendationScore score() {
        return new RecommendationScore(
                userId,
                posting,
                new BigDecimal("45.50"),
                new BigDecimal("20.25"),
                new BigDecimal("10.00"),
                new BigDecimal("75.75"),
                true,
                CALCULATED_AT);
    }
}
