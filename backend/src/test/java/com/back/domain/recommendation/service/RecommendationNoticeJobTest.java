package com.back.domain.recommendation.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.reset;

import com.back.domain.career.dto.CareerProfileSaveRequest;
import com.back.domain.career.dto.CareerProfileSaveRequest.SkillScore;
import com.back.domain.career.repository.CareerProfileRepository;
import com.back.domain.career.service.CareerProfileService;
import com.back.domain.notification.event.NotificationEvent.PostingsRecommended;
import com.back.domain.notification.service.NotificationService;
import com.back.domain.recommendation.repository.RecommendationNoticeRepository;
import com.back.domain.recommendation.repository.RecommendationScoreRepository;
import com.back.domain.recommendation.repository.RecommendationWriter;
import com.back.domain.recommendation.repository.RecommendationWriter.ScoreRow;
import com.back.domain.reference.entity.JobCategory;
import com.back.support.IntegrationTest;
import com.back.support.RecommendationFixture;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Duration;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationContext;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.context.event.ApplicationEvents;
import org.springframework.test.context.event.RecordApplicationEvents;
import org.springframework.transaction.PlatformTransactionManager;

/** 아침 알림이 회원에게 어떤 이벤트를 내보내는지 확인한다. */
@IntegrationTest
@RecordApplicationEvents
class RecommendationNoticeJobTest {

    @Autowired
    private RecommendationNoticeJob job;

    @Autowired
    private RecommendationService service;

    @Autowired
    private CareerProfileService careerProfiles;

    @Autowired
    private Clock clock;

    @Autowired
    private StringRedisTemplate redis;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private ApplicationEvents events;

    @Autowired
    private RecommendationNoticeRepository notices;

    @Autowired
    private RecommendationScoreRepository scoreRepository;

    @MockitoSpyBean
    private RecommendationWriter writer;

    @Autowired
    private CareerProfileRepository careerProfileRepository;

    @Autowired
    private ApplicationContext publisher;

    @Autowired
    private RecommendationMetrics metrics;

    @Autowired
    private PlatformTransactionManager transactionManager;

    @Autowired
    private MeterRegistry meters;

    @MockitoSpyBean
    private NotificationService notifications;

    private RecommendationFixture fixture;
    private long userId;

    @BeforeEach
    void setUp() {
        fixture = new RecommendationFixture(jdbc);
        userId = member();
        newDay();
    }

    @AfterEach
    void cleanUp() {
        fixture.cleanUp();
    }

    /** 직무, 연차, 기술을 다 채우고 베이스 이력서가 있는 회원. */
    private long member() {
        long id = fixture.user();
        fixture.profile(id, 3, "Java");
        jdbc.update("insert into career_profile_job_categories (user_id, job_category) values (?, 'BACKEND')", id);
        // 프로필의 기술을 비워도 점수는 남게 이력서에도 넣는다
        fixture.base(id, "RESUME", "Java");
        // 공고가 올라오기 오래 전에 다 채운 회원이다
        jdbc.update("update career_profiles set filled_at = '2000-01-01' where user_id = ?", id);
        return id;
    }

    private void newDay() {
        redis.delete(redis.keys("recommendation:notice:*"));
    }

    private long posting(String company) {
        long posting = fixture.posting();
        fixture.requirement(posting, "REQUIRED", "Java");
        fixture.requirement(posting, "REQUIRED", "Java");
        jdbc.update(
                "update companies c join job_postings j on j.company_id = c.id set c.name = ? where j.id = ?",
                company,
                posting);
        return posting;
    }

    private List<PostingsRecommended> sent(long user) {
        return events.stream(PostingsRecommended.class)
                .filter(event -> event.userId() == user)
                .toList();
    }

    @Test
    @DisplayName("새 추천 공고가 여러 개여도 회원마다 이벤트는 하나고, 같은 회사의 공고 2건은 수 2 다")
    void oneEventPerUser() {
        posting("가나");
        posting("가나");
        posting("다라");

        job.run();

        assertThat(sent(userId)).hasSize(1);
        assertThat(sent(userId).getFirst().postingCount()).isEqualTo(3);
        assertThat(sent(userId).getFirst().companyNames()).containsExactlyInAnyOrder("가나", "다라");
    }

    @Test
    @DisplayName("마감했거나 마감일이 지났거나 원문이 내려갔거나 직접 가져온 공고는 알리지 않는다")
    void excludesPostings() {
        long closed = posting("마감");
        long expired = posting("기한지남");
        long removed = posting("원문없음");
        long imported = fixture.posting(userId);
        fixture.requirement(imported, "REQUIRED", "Java");
        fixture.requirement(imported, "REQUIRED", "Java");
        posting("접수중");
        // 점수 줄이 이미 있는 채로 바뀐 경우를 본다
        service.calculateForUser(userId);
        jdbc.update("update job_postings set status = 'CLOSED' where id = ?", closed);
        jdbc.update("update job_postings set deadline = '2000-01-01' where id = ?", expired);
        jdbc.update("update job_postings set source_removed_at = current_timestamp(6) where id = ?", removed);

        job.run();

        assertThat(sent(userId)).hasSize(1);
        assertThat(sent(userId).getFirst().postingCount()).isEqualTo(1);
        assertThat(sent(userId).getFirst().companyNames()).containsExactly("접수중");
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "delete from career_profile_job_categories where user_id = ?",
                "delete from career_profile_skills where user_id = ?",
                "update career_profiles set career_years = null where user_id = ?"
            })
    @DisplayName("직무, 연차, 기술을 다 채우지 않은 회원에게는 보내지 않는다")
    void onlyFilledProfile(String emptyOne) {
        posting("가나");
        // 점수 줄이 이미 있는 채로 하나를 비운 경우를 본다
        service.calculateForUser(userId);
        jdbc.update(emptyOne, userId);

        job.run();

        assertThat(sent(userId)).isEmpty();
    }

    @Test
    @DisplayName("같은 날에는 한 번만 보내고, 다음 날에는 그사이 올라온 공고만 알린다")
    void neverTwice() {
        long first = posting("가나");
        job.run();
        posting("다라");
        job.run();
        assertThat(sent(userId)).hasSize(1);

        // 다음 날: 그사이 올라온 것만 알린다
        newDay();
        service.calculateForUser(userId);
        job.run();
        assertThat(sent(userId)).hasSize(2);
        assertThat(sent(userId).getLast().companyNames()).containsExactly("다라");
        assertThat(fixture.scores(userId, first)).noneMatch(row -> row.endsWith("-"));

        // 새 추천 공고가 없으면 보내지 않는다
        newDay();
        job.run();
        assertThat(sent(userId)).hasSize(2);
    }

    @Test
    @DisplayName("알린 공고는 점수 줄을 지우고 다시 계산해도 다시 알리지 않는다")
    void neverTwiceAfterScoreRowsAreRebuilt() {
        long posting = posting("가나");
        job.run();
        jdbc.update("delete from recommendation_scores where posting_id = ?", posting);
        service.calculateForUser(userId);
        newDay();

        job.run();

        assertThat(sent(userId)).hasSize(1);
    }

    @Test
    @DisplayName("보내다 꺼져 공고 처리 기록이 없어도 이미 받은 회원에게는 다시 보내지 않는다")
    void neverTwiceAfterStoppedHalfway() {
        long posting = posting("가나");
        job.run();
        jdbc.update("update job_postings set recommend_notified_at = null where id = ?", posting);
        newDay();

        job.run();

        assertThat(sent(userId)).hasSize(1);
    }

    @Test
    @DisplayName("알림 설정을 켠 회원에게는 추천 알림 한 줄이 공고 수와 함께 저장된다")
    void storedAsNotification() {
        jdbc.update("insert into notification_settings (user_id, recommend_enabled) values (?, true)", userId);
        posting("가나");
        posting("가나");

        job.run();

        assertThat(jdbc.queryForList(
                        "select concat(type, '|', recommend_count) from notifications where user_id = ?",
                        String.class,
                        userId))
                .containsExactly("RECOMMEND|2");
    }

    @Test
    @DisplayName("한 회원에게 보내지 못해도 다른 회원은 받고, 못 보낸 회원의 기록은 남지 않는다")
    void oneFailureDoesNotStopOthers() {
        long other = member();
        long posting = posting("가나");
        doThrow(new IllegalStateException("boom"))
                .when(notifications)
                .save(argThat(event -> event != null && event.userId() == userId));
        double sentBefore = count("recommendation.notice.users", "result", "sent");
        double failedBefore = count("recommendation.notice.users", "result", "failed");
        double postingsBefore = count("recommendation.notice.postings");

        job.run();

        assertThat(sent(other)).hasSize(1);
        assertThat(fixture.scores(userId, posting)).containsExactly("100.00|1|-");
        assertThat(count("recommendation.notice.users", "result", "sent") - sentBefore)
                .isPositive();
        assertThat(count("recommendation.notice.users", "result", "failed") - failedBefore)
                .isEqualTo(1);
        assertThat(count("recommendation.notice.postings") - postingsBefore).isPositive();
    }

    private double count(String name, String... tags) {
        Counter counter = meters.find(name).tags(tags).counter();
        return counter == null ? 0 : counter.count();
    }

    @Test
    @DisplayName("커리어 정보를 고쳐 예전 공고가 새로 추천돼도 알리지 않는다")
    void careerEditDoesNotMakeOldPostingNew() {
        long old = fixture.posting();
        fixture.requirement(old, "REQUIRED", "AWS");
        fixture.requirement(old, "REQUIRED", "AWS");
        job.run();

        jdbc.update(
                "insert into career_profile_skills (user_id, skill_id) select ?, id from skills where name = 'AWS'",
                userId);
        service.calculateForUser(userId);
        assertThat(fixture.scores(userId, old)).containsExactly("100.00|1|-");
        newDay();
        job.run();

        assertThat(sent(userId)).isEmpty();
    }

    @Test
    @DisplayName("처음 채우기 전에 올라온 공고는 알리지 않고, 그 뒤에 올라온 공고는 요건 정리가 며칠 늦어도 알린다")
    void newSinceFilled() {
        LocalDateTime now = LocalDateTime.now(clock);
        jdbc.update("update career_profiles set filled_at = ? where user_id = ?", now.minusDays(5), userId);
        long before = posting("채우기전");
        long late = posting("늦은정리");
        collectedAt(before, now.minusDays(10));
        collectedAt(late, now.minusDays(3));
        jdbc.update("update job_postings set requirement_status = 'PENDING' where id in (?, ?)", before, late);
        job.run();
        assertThat(sent(userId)).isEmpty();

        jdbc.update("update job_postings set requirement_status = 'DONE' where id in (?, ?)", before, late);
        newDay();
        job.run();

        assertThat(sent(userId)).hasSize(1);
        assertThat(sent(userId).getFirst().companyNames()).containsExactly("늦은정리");
    }

    @Test
    @DisplayName("직무, 연차, 기술을 처음 모두 채운 시각을 남기고 다시 저장해도 바꾸지 않는다")
    void filledAtIsTheFirstTime() {
        long id = fixture.user();
        jdbc.update("update users set phone_verified_at = now(6) where id = ?", id);
        long java = jdbc.queryForObject("select id from skills where name = 'Java'", Long.class);

        careerProfiles.save(id, request(List.of(), java));
        assertThat(filledAt(id)).isNull();
        careerProfiles.save(
                id,
                new CareerProfileSaveRequest(
                        List.of(JobCategory.BACKEND), BigDecimal.valueOf(3), null, List.of(), List.of(), List.of()));
        assertThat(filledAt(id)).isNull();
        careerProfiles.save(
                id,
                new CareerProfileSaveRequest(
                        List.of(JobCategory.BACKEND),
                        null,
                        null,
                        List.of(new SkillScore(java, null)),
                        List.of(),
                        List.of()));
        assertThat(filledAt(id)).isNull();
        careerProfiles.save(id, request(List.of(JobCategory.BACKEND), java));
        LocalDateTime first = filledAt(id);
        assertThat(first).isNotNull();
        careerProfiles.save(id, request(List.of(), java));
        careerProfiles.save(id, request(List.of(JobCategory.DATA), java));

        assertThat(filledAt(id)).isEqualTo(first);
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    @DisplayName("보내는 사이에 요건을 다시 정리한 공고는 처리됨으로 적지 않고 다음 실행에서 다시 본다")
    void reorganizedWhileSending(boolean doneBeforeMark) {
        jdbc.update("insert into notification_settings (user_id, recommend_enabled) values (?, true)", userId);
        long changed = posting("가나");
        long same = posting("다라");
        doAnswer(invocation -> {
                    requirementStatus(changed, "PENDING");
                    if (doneBeforeMark) {
                        requirementStatus(changed, "DONE");
                    }
                    return invocation.callRealMethod();
                })
                .when(notifications)
                .save(argThat(event -> event != null && event.userId() == userId));

        job.run();

        assertThat(processedAt(changed)).isNull();
        assertThat(processedAt(same)).isNotNull();

        requirementStatus(changed, "DONE");
        newDay();
        job.run();
        assertThat(processedAt(changed)).isNotNull();
    }

    @Test
    @DisplayName("추천 표시가 있어도 점수가 비어 있으면 후보가 아니다")
    void noScoreIsNotCandidate() {
        long posting = posting("가나");
        jdbc.update(
                "insert into recommendation_scores (user_id, posting_id, is_recommended, calculated_at)"
                        + " values (?, ?, true, now(6))",
                userId,
                posting);

        assertThat(notices.findCandidates(userId, List.of(posting), LocalDate.now(clock)))
                .isEmpty();
    }

    @Test
    @DisplayName("어제 이름표가 남아 있어도 다음 한국 날짜에는 다시 돈다")
    void runsAgainOnNextDate() {
        posting("가나");
        job.run();
        posting("다라");
        RecommendationNoticeJob tomorrow = new RecommendationNoticeJob(
                service,
                notices,
                scoreRepository,
                writer,
                careerProfileRepository,
                publisher,
                metrics,
                redis,
                Clock.offset(clock, Duration.ofDays(1)),
                transactionManager);

        tomorrow.run();

        assertThat(sent(userId)).hasSize(2);
    }

    @Test
    @DisplayName("계산에 실패한 묶음의 공고만 그 회원 발송에서 빼고, 다른 묶음과 다른 회원은 보낸다")
    void failedChunkIsNotSent() {
        long other = member();
        long bad = posting("실패묶음");
        // 다른 테스트가 남긴 공고가 있어도 200 건 떨어진 두 공고는 늘 서로 다른 묶음이다
        for (int i = 0; i < 199; i++) {
            fixture.posting();
        }
        long good = posting("다른묶음");
        // 실패하기 전의 추천 줄이 남아 있다
        service.calculateForUser(userId);
        doAnswer(invocation -> {
                    List<ScoreRow> rows = invocation.getArgument(1);
                    if (rows.stream().anyMatch(row -> row.postingId() == bad)) {
                        throw new IllegalStateException("boom");
                    }
                    return invocation.callRealMethod();
                })
                .when(writer)
                .upsertScores(eq(userId), any(), any());
        double failedBefore = count("recommendation.scores", "result", "failed");

        job.run();

        assertThat(sent(userId)).hasSize(1);
        assertThat(sent(userId).getFirst().companyNames()).containsExactly("다른묶음");
        assertThat(sent(other).getFirst().companyNames()).containsExactlyInAnyOrder("실패묶음", "다른묶음");
        assertThat(fixture.scores(userId, bad)).containsExactly("100.00|1|-");
        assertThat(fixture.scores(userId, good)).noneMatch(row -> row.endsWith("-"));
        assertThat(count("recommendation.scores", "result", "failed")).isGreaterThan(failedBefore);

        // 다음 날: 계산하지 못했던 공고만 그 회원이 받고, 이미 받은 회원은 다시 받지 않는다
        reset(writer);
        newDay();
        job.run();

        assertThat(sent(userId)).hasSize(2);
        assertThat(sent(userId).getLast().companyNames()).containsExactly("실패묶음");
        assertThat(sent(other)).hasSize(1);
    }

    @Test
    @DisplayName("도중에 저장하지 못한 회원이 있으면 다음 날 그 회원만 지난 공고를 받는다")
    void failedUserGetsItNextDay() {
        jdbc.update("insert into notification_settings (user_id, recommend_enabled) values (?, true)", userId);
        long other = member();
        long posting = posting("가나");
        failSaving(userId);

        job.run();

        assertThat(processedAt(posting)).isNull();
        assertThat(notificationCounts(userId)).isEmpty();
        assertThat(sent(other)).hasSize(1);

        reset(notifications);
        posting("다라");
        newDay();
        job.run();

        assertThat(notificationCounts(userId)).containsExactly(2);
        assertThat(sent(other)).hasSize(2);
        assertThat(sent(other).getLast().companyNames()).containsExactly("다라");
        assertThat(processedAt(posting)).isNotNull();
    }

    @Test
    @DisplayName("실패가 있어도 고친 지 3일 지난 공고는 처리됨으로 적고, 늦게 정리한 공고는 남긴다")
    void oldPostingIsProcessedDespiteFailure() {
        LocalDateTime now = LocalDateTime.now(clock);
        long old = posting("오래됨");
        long late = posting("늦은정리");
        collectedAt(old, now.minusDays(10));
        collectedAt(late, now.minusDays(10));
        updatedAt(old, now.minusDays(3).minusMinutes(1));
        updatedAt(late, now.minusDays(1));
        failSaving(userId);

        job.run();

        assertThat(processedAt(old)).isNotNull();
        assertThat(processedAt(late)).isNull();
    }

    @Test
    @DisplayName("실패가 없으면 새 공고를 바로 처리됨으로 적는다")
    void processedWithoutFailure() {
        long posting = posting("가나");

        job.run();

        assertThat(processedAt(posting)).isNotNull();
    }

    private void failSaving(long user) {
        doThrow(new IllegalStateException("boom"))
                .when(notifications)
                .save(argThat(event -> event != null && event.userId() == user));
    }

    private List<Integer> notificationCounts(long user) {
        return jdbc.queryForList("select recommend_count from notifications where user_id = ?", Integer.class, user);
    }

    private void updatedAt(long posting, LocalDateTime time) {
        jdbc.update("update job_postings set updated_at = ? where id = ?", time, posting);
    }

    private void requirementStatus(long posting, String status) {
        jdbc.update("update job_postings set requirement_status = ? where id = ?", status, posting);
    }

    private LocalDateTime processedAt(long posting) {
        return jdbc.queryForObject(
                "select recommend_notified_at from job_postings where id = ?", LocalDateTime.class, posting);
    }

    private static CareerProfileSaveRequest request(List<JobCategory> categories, long skillId) {
        return new CareerProfileSaveRequest(
                categories, BigDecimal.valueOf(3), null, List.of(new SkillScore(skillId, null)), List.of(), List.of());
    }

    private LocalDateTime filledAt(long user) {
        return jdbc.queryForObject(
                "select filled_at from career_profiles where user_id = ?", LocalDateTime.class, user);
    }

    private void collectedAt(long posting, LocalDateTime time) {
        jdbc.update("update job_postings set first_collected_at = ? where id = ?", time, posting);
    }
}
