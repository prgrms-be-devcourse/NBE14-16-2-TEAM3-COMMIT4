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
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;

@IntegrationTest
@ExtendWith(OutputCaptureExtension.class)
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

    private int recommendations(JobPosting posting) {
        return count("select count(*) from recommendation_scores where posting_id = ?", posting.getId());
    }

    @Test
    @DisplayName("(주), ㈜, 주식회사와 빈칸만 다른 이름은 같은 회사로 보고 내린다")
    void nameVariants() {
        posting(company("(주)변형상사"), "v1", "회계");
        posting(company("변형 상사 주식회사"), "v2", "영업");
        posting(company("㈜변형상사"), "v3", "총무");
        posting(company("변형상사랩"), "v4", "인사");

        assertThat(takedownService.takeDown("변형상사", false)).isEqualTo(new TakedownService.Result(3, 0));
    }

    @Test
    @DisplayName("전각 괄호 （주）도 같은 회사로 본다")
    void fullWidthLegalForm() {
        posting(company("（주）전각상사"), "w1", "회계");
        posting(company("(주)전각상사"), "w2", "영업");

        assertThat(takedownService.takeDown("(주)전각상사", false)).isEqualTo(new TakedownService.Result(2, 0));
    }

    @Test
    @DisplayName("전각 괄호를 쓴 회사 이름도 제목에서 (주) 없는 이름까지 가린다")
    void hidesFullWidthName() {
        JobPosting kept = posting(company("（주）전각상사"), "w1", "[전각상사] （주）전각상사 채용");
        apply(user(), kept);

        takedownService.takeDown("전각상사", true);

        assertThat(kept.getTitle()).isEqualTo("[비공개] 비공개 채용");
    }

    @Test
    @DisplayName("표기가 다른 회사의 이름을 가릴 때 제목의 (주) 없는 이름도 가리고 회사 표에서 지운다")
    void hidesNameVariant() {
        JobPosting kept = posting(company("(주)변형상사"), "v1", "[변형상사] (주)변형상사 채용");
        apply(user(), kept);

        takedownService.takeDown("변형상사", true);
        jobPostingRepository.flush();

        assertThat(kept.getTitle()).isEqualTo("[비공개] 비공개 채용");
        assertThat(companyRepository.findFirstByNameOrderById("(주)변형상사")).isEmpty();
    }

    @Test
    @DisplayName("내린 공고가 0건이면 회사 이름 없이 경고를 남긴다")
    void warnsWhenNothingTakenDown(CapturedOutput output) {
        new TakedownRunner(new CrawlProperties("", "", Map.of(), List.of("없는상사"), List.of()), takedownService)
                .run(null);

        assertThat(output)
                .contains("WARN")
                .contains("내린 공고 0건")
                .contains("순번=1")
                .contains("이미 처리한 회사일 수 있음")
                .doesNotContain("없는상사");
    }

    @Test
    @DisplayName("담은 사람이 없는 공고는 지우고, 있는 공고는 회사 이름, 제목, 마감일만 남긴다")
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
        assertThat(jobPostingRepository.findAll().stream()
                        .filter(posting -> posting.getSourceUrl().startsWith("https://jobs.example/")
                                || posting.getId().equals(kept.getId())))
                .extracting(JobPosting::getTitle)
                .containsExactlyInAnyOrder("회계 담당자", "총무", "내 공고");
        assertThat(kept.isTakenDown()).isTrue();
        assertThat(kept.getSourceUrl()).isEqualTo("removed:" + kept.getId());
        assertThat(kept.getStatus()).isEqualTo(PostingStatus.CLOSED);
        assertThat(kept.getCompany().getName()).isEqualTo("시험상사");
        assertThat(List.of(kept)).allSatisfy(posting -> {
            assertThat(posting.getExperience()).isNull();
            assertThat(posting.getMinCareerYears()).isNull();
            assertThat(posting.getDeadline()).isEqualTo(LocalDate.of(2027, 1, 31));
            assertThat(posting.getRegion()).isNull();
        });
        assertThat(recommendations(kept)).isZero();
        assertThat(jobPostingRepository.findVisibleWithCompany(kept.getId(), userId))
                .isPresent();
        assertThat(jobPostingRepository.findVisibleWithCompany(kept.getId(), userId + 1))
                .isEmpty();
        assertThat(takedownService.takeDown("시험상사", false)).isEqualTo(new TakedownService.Result(0, 1));
    }

    private int count(String sql, Object... args) {
        return jdbc.queryForObject(sql, Integer.class, args);
    }

    @Test
    @DisplayName("남기는 공고의 요건과 기술은 지우고, 사용자의 분석 항목과 담기 기록은 남긴다")
    void clearsRequirementsButKeepsUserRecords() {
        JobPosting kept = posting(company("시험상사"), "1", "회계 담당자");
        Long userId = user();
        apply(userId, kept);
        jdbc.update("insert into skills (name) values ('Zq회계')");
        jdbc.update(
                "insert into job_posting_skills (posting_id, skill_id) select ?, id from skills where name = 'Zq회계'",
                kept.getId());
        jdbc.update(
                "insert into posting_requirements (posting_id, kind, content) values (?, 'REQUIRED', '지어낸 요건')",
                kept.getId());
        jdbc.update(
                "insert into posting_requirement_skills (requirement_id, skill_id)"
                        + " select r.id, s.id from posting_requirements r, skills s where r.posting_id = ? and s.name = 'Zq회계'",
                kept.getId());
        jdbc.update(
                "insert into tailored_analyses (user_id, posting_id, bundle_key, status) values (?, ?, ?, 'DONE')",
                userId,
                kept.getId(),
                "b".repeat(64));
        jdbc.update(
                "insert into tailored_analysis_items"
                        + " (analysis_id, requirement_id, requirement_kind, result, posting_quote, suggestion)"
                        + " select a.id, r.id, 'REQUIRED', 'CONFIRMED', '지어낸 인용', '지어낸 제안' from tailored_analyses a, posting_requirements r"
                        + " where a.posting_id = ? and r.posting_id = ?",
                kept.getId(),
                kept.getId());

        Long requirementId = jdbc.queryForObject(
                "select id from posting_requirements where posting_id = ?", Long.class, kept.getId());

        takedownService.takeDown("시험상사", false);
        jobPostingRepository.flush();

        assertThat(count("select count(*) from posting_requirement_skills where requirement_id = ?", requirementId))
                .isZero();
        Long id = kept.getId();
        assertThat(count("select count(*) from posting_requirements where posting_id = ?", id))
                .isZero();
        assertThat(count("select count(*) from job_posting_skills where posting_id = ?", id))
                .isZero();
        assertThat(count("select count(*) from applications where posting_id = ?", id))
                .isEqualTo(1);
        assertThat(count("select count(*) from tailored_analyses where posting_id = ?", id))
                .isEqualTo(1);
        assertThat(count(
                        "select count(*) from tailored_analysis_items i join tailored_analyses a on a.id = i.analysis_id"
                                + " where a.posting_id = ? and i.requirement_id is null",
                        id))
                .isEqualTo(1);
        assertThat(count(
                        "select count(*) from tailored_analysis_items i join tailored_analyses a on a.id = i.analysis_id"
                                + " where a.posting_id = ? and i.posting_quote is null and i.suggestion = '지어낸 제안'",
                        id))
                .isEqualTo(1);
    }

    @Test
    @DisplayName("이름을 가려 제목이 길어지면 200자에서 자른다")
    void hiddenTitleFitsColumn() {
        JobPosting kept = posting(company("토스"), "1", "토스" + "가".repeat(198));
        apply(user(), kept);

        takedownService.takeDown("토스", true);
        jobPostingRepository.flush();

        assertThat(kept.getTitle()).hasSize(200).startsWith("비공개가");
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
        assertThat(kept.getDeadline()).isEqualTo(LocalDate.of(2027, 1, 31));
        assertThat(companyRepository.findFirstByNameOrderById("시험상사")).isEmpty();
    }
}
