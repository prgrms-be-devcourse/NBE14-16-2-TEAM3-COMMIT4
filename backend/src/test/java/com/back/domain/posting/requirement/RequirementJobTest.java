package com.back.domain.posting.requirement;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.back.domain.ai.client.AiReply;
import com.back.domain.posting.crawl.PostingBodyReader;
import com.back.domain.posting.repository.JobPostingRepository;
import com.back.domain.posting.requirement.RequirementOrganizer.Outcome;
import com.back.support.IntegrationTest;
import com.back.support.RequirementFixture;
import com.back.support.RequirementOrganizers;
import com.back.support.ScriptedAiClient;
import jakarta.persistence.EntityManager;
import java.util.List;
import java.util.Optional;
import java.util.stream.LongStream;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Import;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionTemplate;

@IntegrationTest
@Import(RequirementOrganizers.class)
class RequirementJobTest {

    @Autowired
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

        List<Long> targets = jobPostingRepository.findRequirementTargetIds();

        assertThat(targets).contains(pending, retry, busy, again, failedOften).doesNotContain(done, closed, removed);
    }

    @Test
    @DisplayName("다른 서버가 회차를 도는 동안에는 돌지 않아, 같은 공고를 두 번 부르거나 하루 상한을 함께 넘지 않는다")
    void oneServerAtATime() {
        fixture = new RequirementFixture(entityManager, transaction, jdbcTemplate);
        Long first = posting("PENDING");
        Long second = posting("PENDING");
        PostingBodyReader reader = mock(PostingBodyReader.class);
        when(reader.read(anyLong(), anyString(), anyString())).thenReturn(Optional.of("지어낸 원문"));
        JobPostingRepository repository = mock(JobPostingRepository.class);
        when(repository.findRequirementTargetIds()).thenReturn(List.of(first, second));
        ScriptedAiClient aiClient = new ScriptedAiClient();
        RequirementOrganizer organizer = organizers.organizer(aiClient, false, reader);
        RequirementJob other = new RequirementJob(repository, organizer, redis);
        aiClient.then(prompt -> {
            other.runRound();
            return new AiReply("{\"requirements\": []}", ScriptedAiClient.MODEL, 1, 1);
        });
        aiClient.reply("{\"requirements\": []}").reply("{\"requirements\": []}").reply("{\"requirements\": []}");

        new RequirementJob(repository, organizer, redis).runRound();

        assertThat(aiClient.prompts()).hasSize(2);
        assertThat(fixture.status(first)).isEqualTo("DONE");
        assertThat(fixture.status(second)).isEqualTo("DONE");
        // 끝난 회차는 다음 회차를 막지 않는다.
        RequirementOrganizer next = mock(RequirementOrganizer.class);
        when(next.organize(anyLong())).thenReturn(Outcome.SKIPPED);
        new RequirementJob(repository, next, redis).runRound();
        verify(next, times(2)).organize(anyLong());
    }

    @Test
    @DisplayName("한 회차에 스무 건까지만 해 보고, 건너뛴 공고는 세지 않는다")
    void batch() {
        JobPostingRepository repository = mock(JobPostingRepository.class);
        RequirementOrganizer organizer = mock(RequirementOrganizer.class);
        when(repository.findRequirementTargetIds())
                .thenReturn(LongStream.rangeClosed(1, 50).boxed().toList());
        when(organizer.organize(anyLong()))
                .thenAnswer(call -> call.<Long>getArgument(0) <= 10 ? Outcome.SKIPPED : Outcome.DONE);

        new RequirementJob(repository, organizer, redis).runRound();

        verify(organizer, times(30)).organize(anyLong());
    }

    @Test
    @DisplayName("AI 서비스가 바쁘면 회차를 멈추고, 공고 하나의 예외는 다음 공고를 막지 않는다")
    void stopAndIsolate() {
        JobPostingRepository repository = mock(JobPostingRepository.class);
        RequirementOrganizer organizer = mock(RequirementOrganizer.class);
        when(repository.findRequirementTargetIds()).thenReturn(List.of(1L, 2L, 3L));
        when(organizer.organize(1L)).thenThrow(new IllegalStateException());
        when(organizer.organize(2L)).thenReturn(Outcome.STOP);

        new RequirementJob(repository, organizer, redis).runRound();

        verify(organizer, times(2)).organize(anyLong());
    }
}
