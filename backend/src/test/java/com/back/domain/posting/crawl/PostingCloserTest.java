package com.back.domain.posting.crawl;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.back.domain.posting.entity.Company;
import com.back.domain.posting.entity.JobPosting;
import com.back.domain.posting.entity.PostingContent;
import com.back.domain.posting.entity.PostingStatus;
import com.back.domain.posting.repository.CompanyRepository;
import com.back.domain.posting.repository.JobPostingRepository;
import com.back.support.IntegrationTest;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.CannotAcquireLockException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;

@IntegrationTest
@Transactional
class PostingCloserTest {

    // 한국 시간 2027-03-10 00:30. UTC 로는 아직 3월 9일이다.
    private static final Clock CLOCK = Clock.fixed(Instant.parse("2027-03-09T15:30:00Z"), ZoneId.of("Asia/Seoul"));

    @Autowired
    private JobPostingRepository jobPostingRepository;

    @Autowired
    private CompanyRepository companyRepository;

    @Autowired
    private JdbcTemplate jdbc;

    private JobPosting posting(String path, Long ownerUserId, LocalDate deadline) {
        Company company = companyRepository.save(new Company("마감상사", null, null));
        PostingContent content = new PostingContent("회계", null, null, null, null, deadline, null, null, "a".repeat(64));
        String url = "https://closer.example/" + path;
        return jobPostingRepository.saveAndFlush(
                ownerUserId == null
                        ? JobPosting.crawled(company, url, content)
                        : JobPosting.importedBy(ownerUserId, company, url, content));
    }

    private PostingStatus status(JobPosting posting) {
        return jobPostingRepository.findById(posting.getId()).orElseThrow().getStatus();
    }

    @Test
    @DisplayName("마감일이 지난 공고만 닫는다. 마감일 당일과 상시 채용은 열어 둔다")
    void closesExpiredOnly() {
        jdbc.update("insert into users (email, nickname) values ('closer@user.example', '시험')");
        Long userId = jdbc.queryForObject("select id from users where email = 'closer@user.example'", Long.class);
        JobPosting yesterday = posting("yesterday", null, LocalDate.of(2027, 3, 9));
        JobPosting imported = posting("imported", userId, LocalDate.of(2027, 3, 9));
        JobPosting today = posting("today", null, LocalDate.of(2027, 3, 10));
        JobPosting always = posting("always", null, null);

        SimpleMeterRegistry registry = new SimpleMeterRegistry();

        new PostingCloser(jobPostingRepository, new CrawlMetrics(registry), CLOCK).closeExpired();

        // 다른 데이터가 있어도 흔들리지 않게 내가 넣은 수 이상인지만 본다.
        assertThat(registry.counter("crawl.expired").count()).isGreaterThanOrEqualTo(2);

        assertThat(status(yesterday)).isEqualTo(PostingStatus.CLOSED);
        assertThat(status(imported)).isEqualTo(PostingStatus.CLOSED);
        assertThat(status(today)).isEqualTo(PostingStatus.OPEN);
        assertThat(status(always)).isEqualTo(PostingStatus.OPEN);
        // 원문이 내려간 것이 아니므로 적지 않는다.
        assertThat(jobPostingRepository
                        .findById(yesterday.getId())
                        .orElseThrow()
                        .getSourceRemovedAt())
                .isNull();
    }

    @Test
    @DisplayName("다른 작업과 잠금이 겹쳐 실패하면 한 번 더 닫는다")
    void retriesOnceWhenLockConflicts() {
        JobPostingRepository repository = mock(JobPostingRepository.class);
        when(repository.closeExpired(any()))
                .thenThrow(new CannotAcquireLockException("교착"))
                .thenReturn(3);
        SimpleMeterRegistry registry = new SimpleMeterRegistry();

        new PostingCloser(repository, new CrawlMetrics(registry), CLOCK).closeExpired();

        verify(repository, times(2)).closeExpired(any());
        assertThat(registry.counter("crawl.expired").count()).isEqualTo(3);
    }

    @Test
    @DisplayName("다시 해도 실패하면 더 하지 않고 던진다")
    void givesUpAfterSecondConflict() {
        JobPostingRepository repository = mock(JobPostingRepository.class);
        when(repository.closeExpired(any())).thenThrow(new CannotAcquireLockException("교착"));
        PostingCloser closer = new PostingCloser(repository, new CrawlMetrics(new SimpleMeterRegistry()), CLOCK);

        assertThatThrownBy(closer::closeExpired).isInstanceOf(CannotAcquireLockException.class);

        verify(repository, times(2)).closeExpired(any());
    }
}
