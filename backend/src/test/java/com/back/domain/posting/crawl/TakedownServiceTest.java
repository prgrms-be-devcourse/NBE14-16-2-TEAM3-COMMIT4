package com.back.domain.posting.crawl;

import static org.assertj.core.api.Assertions.assertThat;

import com.back.domain.posting.entity.Company;
import com.back.domain.posting.entity.JobPosting;
import com.back.domain.posting.entity.PostingContent;
import com.back.domain.posting.entity.PostingStatus;
import com.back.domain.posting.repository.CompanyRepository;
import com.back.domain.posting.repository.JobPostingRepository;
import com.back.support.IntegrationTest;
import java.time.LocalDate;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;

@IntegrationTest
@Transactional
class TakedownServiceTest {

    @Autowired
    private TakedownService takedownService;

    @Autowired
    private JobPostingRepository jobPostingRepository;

    @Autowired
    private CompanyRepository companyRepository;

    @Autowired
    private JdbcTemplate jdbc;

    private JobPosting posting(Company company, String path, String title) {
        PostingContent content = new PostingContent(
                title, null, "3년 이상", 3, null, LocalDate.of(2027, 1, 31), null, null, "a".repeat(64));
        return jobPostingRepository.saveAndFlush(JobPosting.crawled(company, "https://jobs.example/" + path, content));
    }

    private Company company(String name) {
        return companyRepository.saveAndFlush(new Company(name, null, null));
    }

    private Long user() {
        jdbc.update("insert into users (email, nickname) values ('takedown@user.example', '시험')");
        return jdbc.queryForObject("select id from users where email = 'takedown@user.example'", Long.class);
    }

    private void apply(Long userId, JobPosting posting) {
        jdbc.update("insert into applications (user_id, posting_id) values (?, ?)", userId, posting.getId());
    }

    private void recommend(Long userId, JobPosting posting) {
        jdbc.update(
                "insert into recommendation_scores (user_id, posting_id, required_score, preferred_score,"
                        + " talent_score, total_score, is_recommended) values (?, ?, 0, 0, 0, 0, false)",
                userId,
                posting.getId());
    }

    private int recommendations() {
        return jdbc.queryForObject("select count(*) from recommendation_scores", Integer.class);
    }

    @Test
    @DisplayName("담은 사람이 없는 공고는 지우고, 있는 공고는 회사 이름과 제목만 남긴다")
    void deletesOrClears() {
        Company target = company("시험상사");
        JobPosting kept = posting(target, "1", "회계 담당자");
        posting(target, "2", "영업 관리");
        posting(company("다른물산"), "3", "총무");
        jobPostingRepository.saveAndFlush(JobPosting.importedBy(
                user(),
                target,
                "https://jobs.example/mine",
                new PostingContent("내 공고", null, "신입", 0, 0, null, null, null, null)));
        Long userId = jdbc.queryForObject("select max(id) from users", Long.class);
        apply(userId, kept);
        recommend(userId, kept);

        TakedownService.Result result = takedownService.takeDown("시험상사", false);
        jobPostingRepository.flush();

        assertThat(result).isEqualTo(new TakedownService.Result(1, 1));
        assertThat(jobPostingRepository.findAll())
                .extracting(JobPosting::getTitle)
                .containsExactlyInAnyOrder("회계 담당자", "총무", "내 공고");
        assertThat(kept.isTakenDown()).isTrue();
        assertThat(kept.getSourceUrl()).isEqualTo("removed:" + kept.getId());
        assertThat(kept.getStatus()).isEqualTo(PostingStatus.CLOSED);
        assertThat(kept.getCompany().getName()).isEqualTo("시험상사");
        assertThat(List.of(kept)).allSatisfy(posting -> {
            assertThat(posting.getExperience()).isNull();
            assertThat(posting.getMinCareerYears()).isNull();
            assertThat(posting.getDeadline()).isNull();
            assertThat(posting.getRegion()).isNull();
        });
        assertThat(recommendations()).isZero();
        assertThat(takedownService.takeDown("시험상사", false)).isEqualTo(new TakedownService.Result(0, 1));
    }

    @Test
    @DisplayName("이름까지 지워 달라고 하면 회사와 제목의 이름을 가린다. 이미 비운 공고도 다시 가린다")
    void hidesName() {
        JobPosting kept = posting(company("시험상사"), "1", "시험상사 회계 담당자");
        apply(user(), kept);
        takedownService.takeDown("시험상사", false);
        jobPostingRepository.flush();

        takedownService.takeDown("시험상사", true);
        jobPostingRepository.flush();

        assertThat(kept.getCompany().getName()).isEqualTo("비공개");
        assertThat(kept.getTitle()).isEqualTo("비공개 회계 담당자");
        assertThat(companyRepository.findFirstByNameOrderById("시험상사")).isEmpty();
    }
}
