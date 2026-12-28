package com.back.domain.posting.requirement;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.back.domain.ai.client.AiClient;
import com.back.domain.ai.client.AiReply;
import com.back.domain.ai.client.DisabledAiClient;
import com.back.domain.posting.crawl.PostingBodyReader;
import com.back.domain.posting.repository.JobPostingRepository;
import com.back.domain.posting.requirement.RequirementOrganizer.Outcome;
import com.back.support.IntegrationTest;
import com.back.support.RequirementFixture;
import com.back.support.RequirementOrganizers;
import com.back.support.ScriptedAiClient;
import jakarta.persistence.EntityManager;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.Callable;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.stream.LongStream;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Import;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.transaction.support.TransactionTemplate;

@IntegrationTest
@Import(RequirementOrganizers.class)
class RequirementJobTest {

    @MockitoSpyBean
    private JobPostingRepository jobPostingRepository;

    @Autowired
    private EntityManager entityManager;

    @Autowired
    private TransactionTemplate transaction;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private StringRedisTemplate redis;

    @Autowired
    private RequirementOrganizers organizers;

    private RequirementFixture fixture;

    @AfterEach
    void cleanUp() {
        redis.delete("requirement:round");
        if (fixture != null) {
            fixture.cleanUp();
        }
    }

    private Long posting(String status, String... failures) {
        Long id = fixture.crawled("https://example.com/jobs/job-" + System.nanoTime());
        jdbcTemplate.update("update job_postings set requirement_status = ? where id = ?", status, id);
        for (String failure : failures) {
            String result = failure.equals("SUCCESS") ? "SUCCESS" : "FAILED";
            jdbcTemplate.update(
                    "insert into ai_call_logs (call_type, posting_id, result, counted, error_code, started_at,"
                            + " finished_at) values ('REQUIREMENT', ?, ?, false, ?, now(6), now(6))",
                    id,
                    result,
                    failure.equals("SUCCESS") ? null : failure);
        }
        return id;
    }

    @Test
    @DisplayName("열려 있고 대기 중이거나 실패한 공고를 고른다")
    void targets() {
        fixture = new RequirementFixture(entityManager, transaction, jdbcTemplate);
        Long pending = posting("PENDING");
        Long retry = posting("FAILED", "TIMEOUT", "TIMEOUT");
        Long busy = posting("FAILED", "RATE_LIMITED", "RATE_LIMITED", "RATE_LIMITED");
        Long again = posting("FAILED", "TIMEOUT", "TIMEOUT", "TIMEOUT", "SUCCESS", "TIMEOUT");
        Long failedOften = posting("FAILED", "TIMEOUT", "PROVIDER_ERROR", "INVALID_RESPONSE");
        Long done = posting("DONE");
        Long closed = posting("PENDING");
        jdbcTemplate.update("update job_postings set status = 'CLOSED' where id = ?", closed);
        Long removed = posting("PENDING");
        jdbcTemplate.update("update job_postings set source_url = ? where id = ?", "removed:" + removed, removed);

        List<Long> targets = jobPostingRepository.findRequirementTargets().stream()
                .map(JobPostingRepository.RequirementTarget::getId)
                .toList();

        assertThat(targets).contains(pending, retry, busy, again, failedOften).doesNotContain(done, closed, removed);
    }

    private static RequirementOrganizer only(RequirementOrganizer organizer, Long... ids) {
        RequirementOrganizer spied = spy(organizer);
        doReturn(lane(ids)).when(spied).targets();
        return spied;
    }

    /** 한 줄에 선 대상. */
    private static RequirementOrganizer.Targets lane(Long... ids) {
        return new RequirementOrganizer.Targets(List.of(), List.of(ids), List.of());
    }

    private List<Long> targets(AiClient client, boolean realPostingsEnabled, int cap) {
        return organizers
                .organizer(client, realPostingsEnabled, cap, mock(PostingBodyReader.class))
                .targets()
                .ids();
    }

    @Test
    @DisplayName("AI 연결이 없으면 공고를 조회하지 않고 회차를 끝낸다")
    void notConnectedQueriesNothing() {
        fixture = new RequirementFixture(entityManager, transaction, jdbcTemplate);
        posting("PENDING");

        assertThat(targets(new DisabledAiClient(), true, Integer.MAX_VALUE)).isEmpty();

        verify(jobPostingRepository, never()).findRequirementTargets();
    }

    @Test
    @DisplayName("실제 공고 분석이 꺼져 있으면 시험 주소의 공고와 가져온 공고만 고른다")
    void realPostingsOffTargets() {
        fixture = new RequirementFixture(entityManager, transaction, jdbcTemplate);
        Long test = posting("PENDING");
        Long real = fixture.crawled("https://jobs.real-company.co.kr/" + System.nanoTime());
        Long imported = fixture.imported(fixture.user(), "https://jobs.real-company.co.kr/imported", "본문");

        assertThat(targets(new ScriptedAiClient(), false, Integer.MAX_VALUE))
                .contains(test, imported)
                .doesNotContain(real);
        Long publicPosting = fixture.crawled("https://job.alio.go.kr/recruitview.do?idx=" + System.nanoTime());
        assertThat(targets(new ScriptedAiClient(), true, Integer.MAX_VALUE))
                .contains(test, imported, publicPosting, real);
    }

    @Test
    @DisplayName("한쪽 공고를 읽지 못하면 같은 쪽 다음 공고를 먼저 해 보아, 실제 호출이 양쪽에 번갈아 간다")
    void unreadableOnesDoNotGiveUpTheTurn() {
        fixture = new RequirementFixture(entityManager, transaction, jdbcTemplate);
        String alio = "https://job.alio.go.kr/recruitview.do?idx=";
        posting("PENDING");
        posting("PENDING");
        Long company1 = posting("PENDING");
        Long company2 = posting("PENDING");
        Long public1 = fixture.crawled(alio + System.nanoTime());
        Long public2 = fixture.crawled(alio + System.nanoTime());
        PostingBodyReader reader = mock(PostingBodyReader.class);
        for (Map.Entry<Long, String> body : Map.of(company1, "회사하나", company2, "회사둘", public1, "공공하나", public2, "공공둘")
                .entrySet()) {
            when(reader.read(eq(body.getKey().longValue()), anyString(), anyString()))
                    .thenReturn(Optional.of(body.getValue()));
        }
        fixture.imported(fixture.user(), "https://example.com/jobs/turn-" + System.nanoTime(), "가져온본문");
        ScriptedAiClient aiClient = new ScriptedAiClient();
        String empty = "{\"requirements\": []}";
        aiClient.reply(empty).reply(empty).reply(empty).reply(empty).reply(empty);

        new RequirementJob(organizers.organizer(aiClient, true, reader), redis).runRound();

        assertThat(aiClient.prompts())
                .extracting(prompt ->
                        prompt.content().lines().reduce((title, last) -> last).orElseThrow())
                .containsExactly("가져온본문", "회사하나", "공공하나", "회사둘", "공공둘");
    }

    @Test
    @DisplayName("수집 공고의 하루 상한이 찼으면 가져온 공고만 고른다")
    void capReachedTargets() {
        fixture = new RequirementFixture(entityManager, transaction, jdbcTemplate);
        Long collected = posting("PENDING");
        Long imported = fixture.imported(fixture.user(), "https://example.com/jobs/imported", "본문");

        assertThat(targets(new ScriptedAiClient(), true, 0)).contains(imported).doesNotContain(collected);
    }

    @Test
    @DisplayName("다른 서버가 회차를 도는 동안에는 돌지 않아, 같은 공고를 두 번 부르거나 하루 상한을 함께 넘지 않는다")
    void oneServerAtATime() {
        fixture = new RequirementFixture(entityManager, transaction, jdbcTemplate);
        Long first = posting("PENDING");
        Long second = posting("PENDING");
        PostingBodyReader reader = mock(PostingBodyReader.class);
        when(reader.read(anyLong(), anyString(), anyString())).thenReturn(Optional.of("지어낸 원문"));
        ScriptedAiClient aiClient = new ScriptedAiClient();
        RequirementOrganizer organizer = only(organizers.organizer(aiClient, false, reader), first, second);
        RequirementJob other = new RequirementJob(organizer, redis);
        aiClient.then(prompt -> {
            other.runRound();
            return new AiReply("{\"requirements\": []}", ScriptedAiClient.MODEL, 1, 1);
        });
        aiClient.reply("{\"requirements\": []}").reply("{\"requirements\": []}").reply("{\"requirements\": []}");

        new RequirementJob(organizer, redis).runRound();

        assertThat(aiClient.prompts()).hasSize(2);
        assertThat(fixture.status(first)).isEqualTo("DONE");
        assertThat(fixture.status(second)).isEqualTo("DONE");
        // 끝난 회차는 다음 회차를 막지 않는다.
        RequirementOrganizer next = mock(RequirementOrganizer.class);
        when(next.targets()).thenReturn(lane(first, second));
        when(next.organize(anyLong())).thenReturn(Outcome.SKIPPED);
        new RequirementJob(next, redis).runRound();
        verify(next, times(2)).organize(anyLong());
    }

    @Test
    @DisplayName("원문 읽기 한도가 다 차면 대상을 다시 골라 그 회차의 남은 공고 가운데 빠진 것은 건너뛴다")
    void skipsExhaustedInTheSameRound() {
        RequirementOrganizer organizer = mock(RequirementOrganizer.class);
        when(organizer.targets()).thenReturn(lane(1L, 2L, 3L), lane(3L));
        when(organizer.organize(1L)).thenReturn(Outcome.EXHAUSTED);
        when(organizer.organize(3L)).thenReturn(Outcome.SKIPPED);

        new RequirementJob(organizer, redis).runRound();

        verify(organizer, never()).organize(2L);
        verify(organizer).organize(3L);
    }

    private int collectedToday() {
        return jdbcTemplate.queryForObject(
                "select count(*) from ai_call_logs where user_id is null and call_type = 'REQUIREMENT'"
                        + " and started_at >= current_date",
                Integer.class);
    }

    @Test
    @DisplayName("원문을 읽는 사이 회차 잠금이 다른 서버로 넘어가도 하루 상한을 넘겨 부르지 않는다")
    void capHoldsWhenTheRoundLockIsLost() {
        fixture = new RequirementFixture(entityManager, transaction, jdbcTemplate);
        Long first = posting("PENDING");
        Long second = posting("PENDING");
        ScriptedAiClient aiClient = new ScriptedAiClient();
        aiClient.reply("{\"requirements\": []}").reply("{\"requirements\": []}");
        PostingBodyReader reader = mock(PostingBodyReader.class);
        RequirementOrganizer organizer =
                only(organizers.organizer(aiClient, false, collectedToday() + 1, reader), first, second);
        AtomicBoolean taken = new AtomicBoolean();
        when(reader.read(anyLong(), anyString(), anyString())).thenAnswer(call -> {
            if (taken.compareAndSet(false, true)) {
                redis.delete("requirement:round");
                new RequirementJob(organizer, redis).runRound();
            }
            return Optional.of("지어낸 원문");
        });

        new RequirementJob(organizer, redis).runRound();

        assertThat(aiClient.prompts()).hasSize(1);
    }

    @Test
    @DisplayName("원문을 함께 읽은 두 서버가 마지막 한 자리에 같이 들어와도 한 번만 부른다")
    void lastSlotIsTakenOnce() throws Exception {
        fixture = new RequirementFixture(entityManager, transaction, jdbcTemplate);
        for (int round = 0; round < 5; round++) {
            List<Long> ids = List.of(posting("PENDING"), posting("PENDING"));
            ScriptedAiClient aiClient = new ScriptedAiClient();
            aiClient.reply("{\"requirements\": []}").reply("{\"requirements\": []}");
            CyclicBarrier bothRead = new CyclicBarrier(2);
            PostingBodyReader reader = mock(PostingBodyReader.class);
            when(reader.read(anyLong(), anyString(), anyString())).thenAnswer(call -> {
                bothRead.await(5, TimeUnit.SECONDS);
                return Optional.of("지어낸 원문");
            });
            RequirementOrganizer organizer = organizers.organizer(aiClient, false, collectedToday() + 1, reader);

            try (ExecutorService servers = Executors.newFixedThreadPool(2)) {
                List<Future<Outcome>> outcomes = servers.invokeAll(ids.stream()
                        .<Callable<Outcome>>map(id -> () -> organizer.organize(id))
                        .toList());

                assertThat(List.of(outcomes.get(0).get(), outcomes.get(1).get()))
                        .containsExactlyInAnyOrder(Outcome.DONE, Outcome.SKIPPED);
            }
            assertThat(aiClient.prompts()).hasSize(1);
        }
    }

    @Test
    @DisplayName("회차 잠금을 잃은 서버는 멈추고, 남의 잠금을 늘리거나 풀지 않는다")
    void leavesAnotherServersLock() {
        RequirementOrganizer organizer = mock(RequirementOrganizer.class);
        when(organizer.targets()).thenReturn(lane(1L, 2L));
        when(organizer.organize(1L)).thenAnswer(call -> {
            redis.opsForValue().set("requirement:round", "other-server", Duration.ofSeconds(30));
            return Outcome.DONE;
        });

        new RequirementJob(organizer, redis).runRound();

        verify(organizer, times(1)).organize(anyLong());
        assertThat(redis.opsForValue().get("requirement:round")).isEqualTo("other-server");
        assertThat(redis.getExpire("requirement:round")).isLessThanOrEqualTo(30);
    }

    @Test
    @DisplayName("한 회차에 스무 건까지만 해 보고, 건너뛴 공고는 세지 않는다")
    void batch() {
        RequirementOrganizer organizer = mock(RequirementOrganizer.class);
        when(organizer.targets())
                .thenReturn(new RequirementOrganizer.Targets(
                        List.of(), LongStream.rangeClosed(1, 50).boxed().toList(), List.of()));
        when(organizer.organize(anyLong()))
                .thenAnswer(call -> call.<Long>getArgument(0) <= 10 ? Outcome.SKIPPED : Outcome.DONE);

        new RequirementJob(organizer, redis).runRound();

        verify(organizer, times(30)).organize(anyLong());
    }

    @Test
    @DisplayName("AI 서비스가 바쁘면 회차를 멈추고, 공고 하나의 예외는 다음 공고를 막지 않는다")
    void stopAndIsolate() {
        RequirementOrganizer organizer = mock(RequirementOrganizer.class);
        when(organizer.targets()).thenReturn(lane(1L, 2L, 3L));
        when(organizer.organize(1L)).thenThrow(new IllegalStateException());
        when(organizer.organize(2L)).thenReturn(Outcome.STOP);

        new RequirementJob(organizer, redis).runRound();

        verify(organizer, times(2)).organize(anyLong());
    }

    @Test
    @DisplayName("공고 하나가 Error 로 실패해도 그 공고만 실패로 세고 다음 공고를 정리하며, 세 번이면 다시 하지 않는다")
    void errorFailsOnlyThatPosting() {
        fixture = new RequirementFixture(entityManager, transaction, jdbcTemplate);
        Long broken = posting("PENDING");
        Long fine = posting("PENDING");
        PostingBodyReader reader = mock(PostingBodyReader.class);
        when(reader.read(eq(broken.longValue()), anyString(), anyString())).thenThrow(new StackOverflowError());
        when(reader.read(eq(fine.longValue()), anyString(), anyString())).thenReturn(Optional.of("지어낸 원문"));
        ScriptedAiClient aiClient = new ScriptedAiClient();
        aiClient.reply("{\"requirements\": []}");
        RequirementOrganizer organizer = only(organizers.organizer(aiClient, false, reader), broken, fine);
        RequirementJob job = new RequirementJob(organizer, redis);

        for (int round = 0; round < 4; round++) {
            job.runRound();
        }

        assertThat(fixture.status(broken)).isEqualTo("FAILED");
        assertThat(fixture.status(fine)).isEqualTo("DONE");
        verify(reader, times(3)).read(eq(broken.longValue()), anyString(), anyString());
    }
}
