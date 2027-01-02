package com.back.domain.recommendation.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.verify;

import com.back.domain.career.dto.CareerProfileSaveRequest;
import com.back.domain.career.dto.CareerProfileSaveRequest.SkillScore;
import com.back.domain.career.service.CareerProfileService;
import com.back.domain.document.dto.ManualReviewRequest;
import com.back.domain.document.dto.ReviewConfirmRequest;
import com.back.domain.document.dto.ReviewUpdateRequest;
import com.back.domain.document.entity.DocType;
import com.back.domain.document.entity.ReviewMethod;
import com.back.domain.document.service.BaseDocumentService;
import com.back.domain.document.service.DocumentDeleteService;
import com.back.domain.document.service.DocumentReviewService;
import com.back.domain.recommendation.event.RecommendationStale;
import com.back.domain.recommendation.repository.RecommendationWriter;
import com.back.support.IntegrationTest;
import com.back.support.RecommendationFixture;
import java.math.BigDecimal;
import java.time.Duration;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.context.event.ApplicationEvents;
import org.springframework.test.context.event.RecordApplicationEvents;
import org.springframework.transaction.support.TransactionTemplate;

/** 프로필과 대표 문서를 저장하면 그 회원의 점수가 바로 바뀐다. 커밋 뒤에 계산하므로 테스트를 트랜잭션으로 감싸지 않는다. */
@IntegrationTest
@RecordApplicationEvents
class RecommendationOnSaveTest {

    @Autowired
    private CareerProfileService careerProfileService;

    @Autowired
    private BaseDocumentService baseDocumentService;

    @Autowired
    private DocumentReviewService documentReviewService;

    @Autowired
    private RecommendationService recommendationService;

    @Autowired
    private DocumentDeleteService documentDeleteService;

    @Autowired
    private TransactionTemplate transaction;

    @MockitoSpyBean
    private RecommendationWriter writer;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private ApplicationEvents events;

    private RecommendationFixture fixture;
    private long userId;
    private long postingId;

    @BeforeEach
    void setUp() {
        fixture = new RecommendationFixture(jdbc);
        userId = member();
        postingId = fixture.posting();
        fixture.requirement(postingId, "REQUIRED", "Java");
        fixture.requirement(postingId, "REQUIRED", "Java");
    }

    @AfterEach
    void cleanUp() {
        fixture.cleanUp();
    }

    private long member() {
        long id = fixture.user();
        jdbc.update("update users set phone_verified_at = now(6) where id = ?", id);
        return id;
    }

    private List<SkillScore> skillScores(String... skills) {
        return Arrays.stream(skills)
                .map(name -> new SkillScore(
                        jdbc.queryForObject("select id from skills where name = ?", Long.class, name), null))
                .toList();
    }

    private void saveProfile(long user, String... skills) {
        careerProfileService.save(
                user,
                new CareerProfileSaveRequest(
                        List.of(), BigDecimal.valueOf(3), null, skillScores(skills), List.of(), List.of()));
    }

    private void awaitScore(long user, String expected) {
        await().atMost(Duration.ofSeconds(10))
                .untilAsserted(() -> assertThat(fixture.scores(user, postingId)).containsExactly(expected));
    }

    @Test
    @DisplayName("커리어 프로필을 저장하면 점수를 다시 계산한다")
    void profileSaved() {
        fixture.base(userId, "RESUME");

        saveProfile(userId, "Java");

        awaitScore(userId, "100.00|1|-");
    }

    private long versionOfReview(long reviewId) {
        return jdbc.queryForObject(
                "select document_version_id from normalized_documents where id = ?", Long.class, reviewId);
    }

    /** 검토 결과는 있지만 아직 대표가 아닌 문서. */
    private long reviewNotBase(long user, String docType, String... skills) {
        long review = fixture.base(user, docType, skills);
        jdbc.update("delete from base_documents where user_id = ? and doc_type = ?", user, docType);
        return review;
    }

    @Test
    @DisplayName("대표 이력서를 정하면 점수가 생긴다")
    void firstBaseResume() {
        long review = reviewNotBase(userId, "RESUME", "Java");
        // 저장 서비스로 넣으면 그 신호의 계산이 뒤에 겹칠 수 있어 SQL 로 넣는다
        fixture.profile(userId, 3);

        baseDocumentService.set(userId, DocType.RESUME, versionOfReview(review));

        awaitScore(userId, "100.00|1|-");
    }

    private ReviewUpdateRequest skillsOnly(String... skills) {
        return new ReviewUpdateRequest(List.of(), null, null, List.of(), skillScores(skills), List.of(), List.of());
    }

    @Test
    @DisplayName("대표 문서의 검토 결과를 고치면 점수를 다시 계산한다")
    void baseReviewUpdated() {
        fixture.profile(userId, 3);
        long review = fixture.base(userId, "RESUME");
        recommendationService.calculate(userId, postingId);
        awaitScore(userId, "0.00|0|-");

        documentReviewService.update(userId, review, skillsOnly("Java"));

        awaitScore(userId, "100.00|1|-");
    }

    @Test
    @DisplayName("검토 결과, 대표 이력서, 프로필을 한 번에 저장하면 점수를 한 번만 다시 계산한다")
    void confirmed() {
        long review = reviewNotBase(userId, "RESUME");

        documentReviewService.confirm(
                userId,
                review,
                new ReviewConfirmRequest(
                        skillsOnly("Java"),
                        true,
                        new CareerProfileSaveRequest(
                                List.of(), BigDecimal.valueOf(3), null, List.of(), List.of(), List.of())));

        // 기다리는 같은 알림은 하나로 합쳐져서, 계산한 횟수만 보면 두 번 알린 것을 놓친다
        assertThat(events.stream(RecommendationStale.User.class)).hasSize(1);
        awaitScore(userId, "100.00|1|-");
        awaitUserQueue();
        verify(writer).lockUser(userId);
    }

    @Test
    @DisplayName("대표 이력서를 지우면 점수가 없어진다")
    void baseResumeDeleted() {
        fixture.profile(userId, 3, "Java");
        long review = fixture.base(userId, "RESUME");
        recommendationService.calculate(userId, postingId);
        awaitScore(userId, "100.00|1|-");
        long document = jdbc.queryForObject(
                "select document_id from document_versions where id = ?", Long.class, versionOfReview(review));

        documentDeleteService.deleteDocument(userId, document);

        awaitScore(userId, "-|0|-");
    }

    /** 지금 점수 0점을 저장한 뒤 SQL 로 스킬을 넣는다. 다시 계산하면 100점으로 바뀐다. */
    private void staleScore() {
        fixture.profile(userId, 3);
        fixture.base(userId, "RESUME");
        recommendationService.calculate(userId, postingId);
        jdbc.update(
                "insert into career_profile_skills (user_id, skill_id) select ?, id from skills where name = 'Java'",
                userId);
    }

    /** 회원 계산은 한 스레드에서 차례로 돈다. 뒤에 넣은 다른 회원의 계산이 끝났으면 앞에 줄 선 계산도 없다. */
    private void awaitUserQueue() {
        long other = member();
        fixture.base(other, "RESUME");
        saveProfile(other, "Java");
        awaitScore(other, "100.00|1|-");
    }

    @Test
    @DisplayName("대표가 아닌 문서의 검토 결과를 고치면 계산하지 않는다")
    void otherReviewUpdated() {
        staleScore();
        long review = reviewNotBase(userId, "PORTFOLIO");

        documentReviewService.update(userId, review, skillsOnly("Java"));

        awaitUserQueue();
        assertThat(fixture.scores(userId, postingId)).containsExactly("0.00|0|-");
    }

    @Test
    @DisplayName("저장이 롤백되면 계산하지 않는다")
    void rolledBack() {
        staleScore();

        transaction.executeWithoutResult(status -> {
            saveProfile(userId, "Java");
            status.setRollbackOnly();
        });

        awaitUserQueue();
        assertThat(fixture.scores(userId, postingId)).containsExactly("0.00|0|-");
    }

    @Test
    @DisplayName("계산이 실패해도 프로필은 저장된다")
    void calculationFailed() {
        fixture.base(userId, "RESUME");
        AtomicBoolean called = new AtomicBoolean();
        doAnswer(invocation -> {
                    called.set(true);
                    throw new IllegalStateException("계산 실패");
                })
                .when(writer)
                .lockUser(eq(userId));

        saveProfile(userId, "Java");

        await().atMost(Duration.ofSeconds(10)).untilTrue(called);
        assertThat(jdbc.queryForObject(
                        "select count(*) from career_profile_skills where user_id = ?", Integer.class, userId))
                .isEqualTo(1);
    }

    @Test
    @DisplayName("직접 고른 내용은 그 문서를 대표로 정하면 점수에 들어간다")
    void manualReviewThenBase() {
        fixture.profile(userId, 3);
        long review = reviewNotBase(userId, "RESUME");
        long versionId = versionOfReview(review);
        jdbc.update("delete from normalized_documents where id = ?", review);

        documentReviewService.write(
                userId,
                versionId,
                new ManualReviewRequest(
                        ReviewMethod.MANUAL,
                        List.of(),
                        null,
                        null,
                        List.of(),
                        skillScores("Java"),
                        List.of(),
                        List.of()));
        baseDocumentService.set(userId, DocType.RESUME, versionId);

        awaitScore(userId, "100.00|1|-");
    }
}
