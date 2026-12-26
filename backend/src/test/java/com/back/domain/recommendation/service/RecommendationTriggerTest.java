package com.back.domain.recommendation.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.awaitility.Awaitility.await;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;

import com.back.domain.posting.crawl.CollectedPosting;
import com.back.domain.posting.crawl.PostingBodyReader;
import com.back.domain.posting.crawl.PostingSaver;
import com.back.domain.recommendation.event.RecommendationStale;
import com.back.domain.recommendation.repository.RecommendationWriter;
import com.back.domain.recommendation.repository.RecommendationWriter.ScoreRow;
import com.back.support.IntegrationTest;
import com.back.support.RecommendationFixture;
import com.back.support.RequirementOrganizers;
import com.back.support.ScriptedAiClient;
import io.micrometer.core.instrument.MeterRegistry;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.context.annotation.Import;
import org.springframework.dao.CannotAcquireLockException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.transaction.support.TransactionTemplate;

@IntegrationTest
@Import(RequirementOrganizers.class)
class RecommendationTriggerTest {

    // 부를 때마다 오늘을 읽으면 자정을 넘기는 사이에 마감일이 달라져 내용이 바뀐 것으로 본다
    private static final LocalDate DEADLINE = LocalDate.now().plusDays(30);

    @Autowired
    private RecommendationService service;

    @Autowired
    private ApplicationEventPublisher events;

    @Autowired
    private TransactionTemplate transaction;

    @Autowired
    private RequirementOrganizers organizers;

    @Autowired
    private PostingSaver saver;

    @Autowired
    private StringRedisTemplate redis;

    @Autowired
    private JdbcTemplate jdbc;

    @MockitoSpyBean
    private RecommendationWriter writer;

    @Autowired
    private MeterRegistry meters;

    private RecommendationFixture fixture;
    private long userId;
    private long postingId;

    @BeforeEach
    void setUp() {
        fixture = new RecommendationFixture(jdbc);
        userId = fixture.user();
        fixture.profile(userId, 3, "Java");
        fixture.base(userId, "RESUME");
        postingId = fixture.posting();
        fixture.requirement(postingId, "REQUIRED", "Java");
        fixture.requirement(postingId, "REQUIRED", "Java");
    }

    @AfterEach
    void cleanUp() {
        jdbc.update("delete from ai_call_logs where posting_id = ?", postingId);
        fixture.cleanUp();
    }

    private void publish(RecommendationStale stale) {
        transaction.executeWithoutResult(status -> events.publishEvent(stale));
    }

    private void awaitScore(long user, long posting, String expected) {
        await().atMost(Duration.ofSeconds(10))
                .untilAsserted(() -> assertThat(fixture.scores(user, posting)).containsExactly(expected));
    }

    private void markNotified() {
        service.calculate(userId, postingId);
        jdbc.update("update recommendation_scores set notified_at = '2026-12-24 09:00:00' where user_id = ?", userId);
    }

    @Test
    @DisplayName("회원이 바뀌었다는 알림이 커밋되면 그 회원의 점수를 계산한다")
    void userStale() {
        publish(new RecommendationStale.User(userId));

        awaitScore(userId, postingId, "100.00|1|-");
    }

    @Test
    @DisplayName("공고가 바뀌었다는 알림이 커밋되면 대상 회원의 점수를 계산한다")
    void postingStale() {
        publish(new RecommendationStale.Posting(postingId));

        awaitScore(userId, postingId, "100.00|1|-");
    }

    @Test
    @DisplayName("요건을 다시 정리해도 알림을 보낸 시각은 남고, 새 요건으로 다시 계산한다")
    void reorganizeKeepsNotifiedAt() {
        markNotified();
        jdbc.update("update job_postings set requirement_status = 'PENDING' where id = ?", postingId);
        PostingBodyReader bodyReader = mock(PostingBodyReader.class);
        org.mockito.Mockito.when(bodyReader.read(anyLong(), any(), any()))
                .thenReturn(Optional.of("자바와 AWS 를 다루는 분을 찾습니다."));
        ScriptedAiClient aiClient = new ScriptedAiClient().reply("""
                {"requirements": [
                  {"kind": "REQUIRED", "content": "백엔드 언어 경험", "skills": [{"name": "Java"}]},
                  {"kind": "REQUIRED", "content": "클라우드 운영", "skills": [{"name": "AWS"}]}
                ]}
                """);

        organizers.organizer(aiClient, false, bodyReader).organize(postingId);

        awaitScore(userId, postingId, "50.00|0|2026-12-24 09:00:00.000000");
    }

    @Test
    @DisplayName("같은 주소의 요건을 복사해 온 가져온 공고도 주인의 점수를 계산한다")
    void copiedRequirementsAreCalculated() {
        long source = fixture.posting(fixture.user());
        fixture.requirement(source, "REQUIRED", "Java");
        fixture.requirement(source, "REQUIRED", "Java");
        long mine = fixture.posting(userId);
        jdbc.update("update job_postings set content_hash = repeat('a', 64) where id in (?, ?)", source, mine);
        jdbc.update(
                "update job_postings set requirement_status = 'PENDING',"
                        + " source_url = (select url from (select source_url as url from job_postings where id = ?) s)"
                        + " where id = ?",
                source,
                mine);

        organizers
                .organizer(new ScriptedAiClient(), false, mock(PostingBodyReader.class))
                .organize(mine);

        awaitScore(userId, mine, "100.00|1|-");
    }

    @Test
    @DisplayName("수집에서 내용이 바뀐 공고는 요건을 다시 정리할 때까지 추천에서 뺀다")
    void recollectClearsScore() {
        CollectedPosting first = collected("회계 담당자", null);
        long collectedId = collect(first);
        service.calculate(userId, collectedId);
        jdbc.update(
                "update recommendation_scores set notified_at = '2026-12-24 09:00:00' where posting_id = ?",
                collectedId);

        collect(collected("재무 담당자", null, first.sourceUrl()));

        assertThat(fixture.scores(userId, collectedId)).containsExactly("-|0|2026-12-24 09:00:00.000000");
    }

    @Test
    @DisplayName("직무만 바뀌거나 마감 공고가 다시 열리면 다시 계산한다")
    void recategorizeAndReopenRecalculate() {
        CollectedPosting first = collected("회계 담당자", null);
        long collectedId = collect(first);

        collect(collected("회계 담당자", com.back.domain.reference.entity.JobCategory.ACCOUNTING, first.sourceUrl()));
        awaitScore(userId, collectedId, "100.00|1|-");

        jdbc.update("delete from recommendation_scores where posting_id = ?", collectedId);
        jdbc.update("update job_postings set status = 'CLOSED' where id = ?", collectedId);
        collect(collected("회계 담당자", com.back.domain.reference.entity.JobCategory.ACCOUNTING, first.sourceUrl()));
        awaitScore(userId, collectedId, "100.00|1|-");
    }

    @Test
    @DisplayName("수집처가 알려 준 학력이 바뀌면 알림을 보낸 시각을 남기고 다시 계산한다")
    void collectedEducationChangeKeepsNotifiedAt() {
        CollectedPosting first = collected("회계 담당자", null);
        long collectedId = collect(first);
        service.calculate(userId, collectedId);
        jdbc.update(
                "update recommendation_scores set notified_at = '2026-12-24 09:00:00' where posting_id = ?",
                collectedId);

        saver.save(new CollectedPosting(
                "추천수집회사",
                "회계 담당자",
                null,
                null,
                DEADLINE,
                first.sourceUrl(),
                null,
                com.back.domain.reference.entity.Education.BACHELOR));

        await().atMost(Duration.ofSeconds(10))
                .untilAsserted(() -> assertThat(fixture.scores(userId, collectedId))
                        .singleElement()
                        .asString()
                        .doesNotStartWith("-")
                        .endsWith("2026-12-24 09:00:00.000000"));
    }

    @Test
    @DisplayName("학력을 주지 않는 수집처의 공고는 다시 수집해도 학력 줄을 찾지 않는다")
    void skipsEducationForCollectorsWithoutIt() {
        CollectedPosting first = collected("회계 담당자", null);
        long id = collect(first);
        jdbc.update(
                "insert into posting_requirements (posting_id, kind, content, min_education, sort_order)"
                        + " values (?, 'REQUIRED', '학사 이상', 'BACHELOR', -1)",
                id);

        saver.save(first);

        assertThat(jdbc.queryForObject(
                        "select count(*) from posting_requirements where posting_id = ? and sort_order = -1",
                        Integer.class,
                        id))
                .isEqualTo(1);
    }

    private CollectedPosting collected(String title, com.back.domain.reference.entity.JobCategory category) {
        return collected(title, category, "https://example.com/collected/" + UUID.randomUUID());
    }

    private CollectedPosting collected(
            String title, com.back.domain.reference.entity.JobCategory category, String url) {
        return new CollectedPosting("추천수집회사", title, null, null, DEADLINE, url, category);
    }

    /** 저장하고 요건 정리를 마친 것처럼 만든다. 처음 저장할 때만 요건을 넣는다. */
    private long collect(CollectedPosting posting) {
        saver.save(posting);
        long id = jdbc.queryForObject(
                "select id from job_postings where source_url = ?", Long.class, posting.sourceUrl());
        if (jdbc.queryForObject("select count(*) from posting_requirements where posting_id = ?", Integer.class, id)
                == 0) {
            fixture.requirement(id, "REQUIRED", "Java");
            fixture.requirement(id, "REQUIRED", "Java");
            jdbc.update("update job_postings set requirement_status = 'DONE' where id = ?", id);
            fixture.remember(id);
        }
        return id;
    }

    @Test
    @DisplayName("마감한 공고에는 새 줄을 만들지 않는다")
    void closedPostingGetsNoNewRow() {
        jdbc.update("update job_postings set status = 'CLOSED' where id = ?", postingId);

        service.calculateForPosting(postingId);

        assertThat(fixture.scores(userId, postingId)).isEmpty();
    }

    @Test
    @DisplayName("잠금을 얻지 못하면 한 번 다시 한다")
    void retriesOnce() {
        doThrow(new CannotAcquireLockException("deadlock"))
                .doCallRealMethod()
                .when(writer)
                .upsertScores(eq(userId), any(), any());

        service.calculate(userId, postingId);

        assertThat(fixture.scores(userId, postingId)).containsExactly("100.00|1|-");
    }

    @Test
    @DisplayName("한 회원의 계산이 실패해도 다른 회원은 계산한다")
    void oneUserFailureDoesNotStopOthers() {
        long other = fixture.user();
        fixture.profile(other, 3, "Java");
        fixture.base(other, "RESUME");
        doThrow(new IllegalStateException("boom")).when(writer).upsertScores(eq(userId), any(), any());
        double failed =
                meters.counter("recommendation.scores", "result", "failed").count();

        service.calculateForPosting(postingId);

        assertThat(meters.counter("recommendation.scores", "result", "failed").count() - failed)
                .isEqualTo(1);

        assertThat(fixture.scores(userId, postingId)).isEmpty();
        assertThat(fixture.scores(other, postingId)).containsExactly("100.00|1|-");
    }

    @Test
    @DisplayName("새벽 계산은 대상 회원 전체를 하루에 한 번만 돈다")
    void nightly() {
        redis.delete(redis.keys("recommendation:nightly:*"));
        // 두 번 도는 사이에 날짜가 바뀌지 않게 시계를 멈춘다
        RecommendationNightlyJob nightlyJob = new RecommendationNightlyJob(
                service, redis, Clock.fixed(Instant.parse("2031-01-01T00:00:00Z"), ZoneOffset.UTC));

        nightlyJob.run();
        assertThat(fixture.scores(userId, postingId)).containsExactly("100.00|1|-");

        jdbc.update("delete from recommendation_scores where user_id = ?", userId);
        nightlyJob.run();
        assertThat(fixture.scores(userId, postingId)).isEmpty();
    }

    @Test
    @DisplayName("가운데 묶음이 실패해도 다음 묶음은 계산하고, 전체는 실패로 남긴다")
    void middleChunkFailureDoesNotStopLaterChunks() {
        List<Long> ids = new ArrayList<>(List.of(postingId));
        for (int i = 0; i < 400; i++) {
            ids.add(fixture.posting());
        }
        // 다른 테스트가 남긴 공고가 앞에 있어도 200 씩 떨어진 셋은 늘 서로 다른 묶음이다
        long middle = ids.get(200);
        long last = ids.get(400);
        for (long id : List.of(middle, last)) {
            fixture.requirement(id, "REQUIRED", "Java");
            fixture.requirement(id, "REQUIRED", "Java");
        }
        doAnswer(invocation -> {
                    List<ScoreRow> rows = invocation.getArgument(1);
                    if (rows.stream().anyMatch(row -> row.postingId() == middle)) {
                        throw new IllegalStateException("boom");
                    }
                    return invocation.callRealMethod();
                })
                .when(writer)
                .upsertScores(eq(userId), any(), any());
        double failedRuns = runs("failed");

        assertThatThrownBy(() -> service.calculateForUser(userId)).hasMessageContaining("boom");

        assertThat(fixture.scores(userId, postingId)).containsExactly("100.00|1|-");
        assertThat(fixture.scores(userId, middle)).isEmpty();
        assertThat(fixture.scores(userId, last)).containsExactly("100.00|1|-");
        assertThat(runs("failed") - failedRuns).isEqualTo(1);
    }

    private double runs(String result) {
        return meters.counter("recommendation.users", "result", result).count();
    }

    @Test
    @DisplayName("공고 계산이 밀려 있어도 회원 변경은 기다리지 않는다")
    void userChangeDoesNotWaitForPostings() {
        long other = fixture.user();
        fixture.profile(other, 3, "Java");
        fixture.base(other, "RESUME");
        CountDownLatch release = new CountDownLatch(1);
        CountDownLatch blocked = block(other, release);
        try {
            publish(new RecommendationStale.Posting(postingId));
            awaitLatch(blocked);

            // 공고 계산이 이미 지나간 회원이 바꾼다
            jdbc.update("delete from career_profile_skills where user_id = ?", userId);
            publish(new RecommendationStale.User(userId));

            awaitScore(userId, postingId, "0.00|0|-");
            assertThat(fixture.scores(other, postingId)).isEmpty();
        } finally {
            release.countDown();
        }
        awaitScore(other, postingId, "100.00|1|-");
    }

    @Test
    @DisplayName("같은 회원을 두 쪽에서 계산해도 옛 값이 남지 않는다")
    void sameUserFromBothSidesKeepsNewestValue() {
        CountDownLatch release = new CountDownLatch(1);
        CountDownLatch blocked = block(userId, release);
        jdbc.update(
                "update posting_requirement_skills set skill_id = (select id from skills where name = 'AWS')"
                        + " where requirement_id = (select max(id) from posting_requirements where posting_id = ?)",
                postingId);
        try {
            // 공고 쪽이 AWS 가 없는 옛 값을 읽고 쓰기 직전에 멈춘다
            publish(new RecommendationStale.Posting(postingId));
            awaitLatch(blocked);

            jdbc.update(
                    "insert into career_profile_skills (user_id, skill_id) select ?, id from skills where name = 'AWS'",
                    userId);
            publish(new RecommendationStale.User(userId));
            // 잠금이 없다면 회원 쪽이 이 사이에 새 값을 쓰고, 풀려난 공고 쪽이 옛 값으로 덮는다
            await().pollDelay(Duration.ofSeconds(1)).until(() -> true);
        } finally {
            release.countDown();
        }

        awaitScore(userId, postingId, "100.00|1|-");
        await().during(Duration.ofSeconds(1))
                .untilAsserted(
                        () -> assertThat(fixture.scores(userId, postingId)).containsExactly("100.00|1|-"));
    }

    /** 이 회원의 첫 쓰기를 release 까지 붙잡는다. 돌려주는 래치는 붙잡혔을 때 열린다. */
    private CountDownLatch block(long user, CountDownLatch release) {
        CountDownLatch blocked = new CountDownLatch(1);
        AtomicBoolean first = new AtomicBoolean(true);
        doAnswer(invocation -> {
                    if (first.getAndSet(false)) {
                        blocked.countDown();
                        awaitLatch(release);
                    }
                    return invocation.callRealMethod();
                })
                .when(writer)
                .upsertScores(eq(user), any(), any());
        return blocked;
    }

    private static void awaitLatch(CountDownLatch latch) {
        try {
            assertThat(latch.await(20, TimeUnit.SECONDS)).isTrue();
        } catch (InterruptedException e) {
            throw new IllegalStateException(e);
        }
    }
}
