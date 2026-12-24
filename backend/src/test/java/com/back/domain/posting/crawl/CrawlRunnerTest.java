package com.back.domain.posting.crawl;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;

import com.back.domain.posting.entity.Company;
import com.back.domain.posting.entity.JobPosting;
import com.back.domain.posting.entity.PostingContent;
import com.back.domain.posting.entity.PostingStatus;
import com.back.domain.posting.entity.RequirementStatus;
import com.back.domain.posting.entity.SourceType;
import com.back.domain.posting.repository.CompanyRepository;
import com.back.domain.posting.repository.JobPostingRepository;
import com.back.domain.reference.entity.JobCategory;
import com.back.domain.reference.entity.Region;
import com.back.domain.reference.repository.RegionRepository;
import com.back.support.TestcontainersConfiguration;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.Meter;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import jakarta.persistence.EntityManager;
import java.time.LocalDate;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.IntStream;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.annotation.Transactional;

/** 가짜 사이트를 끝까지 돌려 DB, 숫자, 로그를 본다. */
@SpringBootTest(
        useMainMethod = SpringBootTest.UseMainMethod.ALWAYS,
        properties = "app.crawl.blocked-companies=내려 달라고 한 회사")
@ActiveProfiles("test")
@Import(TestcontainersConfiguration.class)
@ExtendWith(OutputCaptureExtension.class)
@Transactional
class CrawlRunnerTest {

    /** 상세 페이지의 본문 자리에 넣는 지어낸 글. 어디에도 남으면 안 된다. */
    private static final String BODY = "본문표시글";

    @Autowired
    private PostingSaver saver;

    @Autowired
    private JobPostingRepository jobPostingRepository;

    @Autowired
    private RegionRepository regionRepository;

    @Autowired
    private PostingCloser closer;

    @Autowired
    private PostingChangeNotifier notifier;

    @Autowired
    private CompanyRepository companyRepository;

    @Autowired
    private EntityManager entityManager;

    private final FakeSite site = new FakeSite();
    private final SimpleMeterRegistry registry = new SimpleMeterRegistry();

    @BeforeEach
    void pages() {
        list("/1", "/2");
        posting("/1", "가나상사", "회계 담당자", "경력 3년 이상", "2027-01-31");
        posting("/2", "다라물산", "영업 관리", "신입", "");
    }

    private void list(String... paths) {
        StringBuilder html = new StringBuilder();
        for (String path : paths) {
            html.append("<a class='posting' href='/careers").append(path).append("'>보기</a>");
        }
        site.html(FakeSiteCollector.LIST, html.toString());
    }

    private void posting(String path, String company, String title, String experience, String deadline) {
        site.html(FakeSiteCollector.LIST + path, """
                <span class='company'>%s</span><h1>%s</h1><span class='region'>시험지역</span>
                <span class='experience'>%s</span><span class='deadline'>%s</span>
                <div class='description'>%s</div>
                """.formatted(company, title, experience, deadline, BODY));
    }

    private CrawlRunner runner(String contact, boolean enabled, PostingCollector... collectors) {
        return runner(registry, contact, enabled, collectors);
    }

    private CrawlRunner runner(MeterRegistry meters, String contact, boolean enabled, PostingCollector... collectors) {
        return runner(meters, "", contact, enabled, collectors);
    }

    private CrawlRunner runner(
            MeterRegistry meters, String runOnce, String contact, boolean enabled, PostingCollector... collectors) {
        CrawlProperties properties = new CrawlProperties(
                runOnce,
                contact,
                Map.of(
                        "fake-site",
                        new CrawlProperties.Collector(enabled),
                        "broken",
                        new CrawlProperties.Collector(true)),
                List.of(),
                List.of());
        return new CrawlRunner(
                List.of(collectors),
                properties,
                site,
                new RequestThrottle(() -> 0L, duration -> {}),
                saver,
                closer,
                notifier,
                new CrawlMetrics(meters));
    }

    private void crawl() {
        runner("team@jobs.example", true, new FakeSiteCollector()).run("all");
        entityManager.flush();
        entityManager.clear();
    }

    /** 가짜 사이트에서 모은 공고만. 다른 데이터가 있어도 확인이 흔들리지 않는다. */
    private List<JobPosting> collected() {
        return jobPostingRepository.findAll().stream()
                .filter(posting -> posting.getSourceUrl().startsWith("https://jobs.example/"))
                .toList();
    }

    private double count(String result) {
        return registry.counter("crawl.postings", "collector", "fake-site", "result", result)
                .count();
    }

    private double runs(String collector, String outcome) {
        return registry.counter("crawl.runs", "collector", collector, "outcome", outcome)
                .count();
    }

    @Test
    @DisplayName("사실 값과 링크만 저장한다. 본문과 직무는 비어 있고 본문은 로그에도 없다")
    void savesFactsOnly(CapturedOutput output) {
        regionRepository.save(new Region("시험지역"));

        crawl();

        assertThat(collected()).extracting(JobPosting::getTitle).containsExactlyInAnyOrder("회계 담당자", "영업 관리");
        JobPosting posting = jobPostingRepository
                .findByOwnerUserIdIsNullAndSourceUrl("https://jobs.example/careers/1")
                .orElseThrow();
        assertThat(posting.getSourceType()).isEqualTo(SourceType.CRAWLED);
        assertThat(posting.getCompany().getName()).isEqualTo("가나상사");
        assertThat(posting.getExperience()).isEqualTo("경력 3년 이상");
        assertThat(posting.getMinCareerYears()).isEqualTo(3);
        assertThat(posting.getMaxCareerYears()).isNull();
        assertThat(posting.getDeadline()).isEqualTo(LocalDate.of(2027, 1, 31));
        assertThat(posting.getRegion().getName()).isEqualTo("시험지역");
        assertThat(posting.getDescription()).isNull();
        assertThat(posting.getJobCategory()).isNull();
        assertThat(posting.getRequirementStatus()).isEqualTo(RequirementStatus.PENDING);
        assertThat(output).doesNotContain(BODY);
        assertThat(count("fetched")).isEqualTo(2);
        assertThat(count("created")).isEqualTo(2);
        assertThat(runs("fake-site", "success")).isEqualTo(1);
        assertThat(registry.find("crawl.last.success.timestamp").gauge().value())
                .isPositive();
    }

    @Test
    @DisplayName("두 번 돌려도 늘지 않고, 사실 값이 바뀐 공고만 고친다")
    void secondRun() {
        crawl();
        posting("/1", "가나상사", "재무 담당자", "경력 3년 이상", "2027-01-31");

        crawl();

        assertThat(collected()).extracting(JobPosting::getTitle).containsExactlyInAnyOrder("재무 담당자", "영업 관리");
        assertThat(count("updated")).isEqualTo(1);
        assertThat(count("duplicate")).isEqualTo(1);
    }

    @Test
    @DisplayName("내용이 바뀐 공고만 요건을 다시 정리하게 PENDING 으로 되돌린다")
    void changedBecomesPendingAgain() {
        crawl();
        entityManager
                .createQuery("update JobPosting p set p.requirementStatus = :done"
                        + " where p.sourceUrl like 'https://jobs.example/%'")
                .setParameter("done", RequirementStatus.DONE)
                .executeUpdate();
        posting("/1", "가나상사", "재무 담당자", "경력 5년 이상", "2027-02-28");

        crawl();

        JobPosting changed = jobPostingRepository
                .findByOwnerUserIdIsNullAndSourceUrl("https://jobs.example/careers/1")
                .orElseThrow();
        assertThat(changed.getTitle()).isEqualTo("재무 담당자");
        assertThat(changed.getDeadline()).isEqualTo(LocalDate.of(2027, 2, 28));
        assertThat(changed.getRequirementStatus()).isEqualTo(RequirementStatus.PENDING);
        JobPosting unchanged = jobPostingRepository
                .findByOwnerUserIdIsNullAndSourceUrl("https://jobs.example/careers/2")
                .orElseThrow();
        assertThat(unchanged.getRequirementStatus()).isEqualTo(RequirementStatus.DONE);
    }

    @Test
    @DisplayName("원문이 그대로이고 수집이 읽지 못하면 이미 채워진 연차 구간은 지우지 않는다")
    void keepsCareerYears() {
        posting("/1", "가나상사", "회계 담당자", "경력 우대", "2027-01-31");
        posting("/2", "다라물산", "영업 관리", "경력 우대", "");
        crawl();
        entityManager
                .createQuery("update JobPosting p set p.minCareerYears = 3, p.maxCareerYears = 5"
                        + " where p.sourceUrl like 'https://jobs.example/%'")
                .executeUpdate();
        posting("/1", "가나상사", "재무 담당자", "경력 우대", "2027-01-31");

        crawl();

        assertThat(count("updated")).isEqualTo(1);
        assertThat(collected()).allSatisfy(posting -> {
            assertThat(posting.getMinCareerYears()).isEqualTo(3);
            assertThat(posting.getMaxCareerYears()).isEqualTo(5);
        });
    }

    @Test
    @DisplayName("지역 표가 채워지면 다음 수집에서 지역을 채운다")
    void regionFilledLater() {
        crawl();
        regionRepository.save(new Region("시험지역"));

        crawl();

        assertThat(collected())
                .allSatisfy(posting -> assertThat(posting.getRegion()).isNotNull());
    }

    @Test
    @DisplayName("공고 하나가 실패해도 나머지는 모으고, 실패 내용의 예외 메시지는 로그에 남기지 않는다")
    void oneFailureDoesNotStopOthers(CapturedOutput output) {
        list("/1", "/missing", "/bad", "/2");
        posting("/bad", "가나상사", "총무", "신입", BODY);

        crawl();

        assertThat(collected()).hasSize(2);
        assertThat(count("failed")).isEqualTo(2);
        assertThat(runs("fake-site", "success")).isEqualTo(1);
        assertThat(output)
                .contains("DateTimeParseException")
                .contains("REQUEST https://jobs.example/careers/missing status=404")
                .doesNotContain(BODY);
    }

    @Test
    @DisplayName("모든 공고가 실패하면 실패한 실행으로 센다")
    void allFailed() {
        list("/missing");

        crawl();

        assertThat(runs("fake-site", "failed")).isEqualTo(1);
        assertThat(registry.find("crawl.last.success.timestamp").gauge()).isNull();
    }

    @Test
    @DisplayName("숫자를 남기다 오류가 나도 저장하고 성공으로 끝낸다")
    void metricFailureDoesNotChangeResult(CapturedOutput output) {
        MeterRegistry broken = new SimpleMeterRegistry() {
            @Override
            protected Counter newCounter(Meter.Id id) {
                throw new IllegalStateException(BODY);
            }
        };

        runner(broken, "team@jobs.example", true, new FakeSiteCollector()).run("all");

        assertThat(collected()).hasSize(2);
        assertThat(output)
                .contains("outcome=SUCCESS")
                .doesNotContain("공고 하나 실패")
                .doesNotContain(BODY);
    }

    @Test
    @DisplayName("접속을 막으면 그 수집기는 멈추고 다른 수집기는 돈다")
    void blockedStopsOnlyThatCollector() {
        site.status("https://jobs.example/careers/1", 429);

        runner("team@jobs.example", true, new BrokenCollector(), new FakeSiteCollector())
                .run("all");

        assertThat(runs("broken", "failed")).isEqualTo(1);
        assertThat(runs("fake-site", "blocked")).isEqualTo(1);
        assertThat(site.requested).doesNotContain("https://jobs.example/careers/2");
    }

    @Test
    @DisplayName("꺼진 수집기와 연락처가 빈 설정은 요청하지 않는다")
    void disabledOrNoContact() {
        runner("team@jobs.example", false, new FakeSiteCollector()).run("fake-site");
        runner(" ", true, new FakeSiteCollector()).run("all");

        assertThat(site.requested).isEmpty();
    }

    @Test
    @DisplayName("실행당 상한까지만 읽는다")
    void limitPerRun() {
        list(Collections.nCopies(CrawlRunner.MAX_POSTINGS_PER_RUN + 1, "/1").toArray(String[]::new));

        crawl();

        assertThat(count("fetched")).isEqualTo(CrawlRunner.MAX_POSTINGS_PER_RUN);
    }

    @Test
    @DisplayName("수집기가 공식 API 로 적은 호스트는 robots.txt 를 읽지 않는다")
    void apiCollectorSkipsRobots() {
        site.status("https://jobs.example/robots.txt", 400);
        PostingCollector api = new FakeSiteCollector() {
            @Override
            public Set<String> apiHosts() {
                return hosts();
            }
        };

        runner("team@jobs.example", true, api).run("all");

        assertThat(collected()).hasSize(2);
        assertThat(site.requested).doesNotContain("https://jobs.example/robots.txt");
    }

    @Test
    @DisplayName("상한을 정한 수집기는 100건을 넘겨 저장하고, 다 읽었으면 사라진 공고도 판단한다")
    void collectorSetsItsOwnLimit() {
        crawl();
        int total = CrawlRunner.MAX_POSTINGS_PER_RUN + 1;
        PostingCollector many = new FakeSiteCollector() {
            @Override
            public int maxPostings() {
                return total;
            }

            @Override
            public List<PostingTask> list(CrawlSession session) {
                return IntStream.range(0, total)
                        .<PostingTask>mapToObj(number -> () -> new CollectedPosting(
                                "가나상사", "총무 " + number, null, null, null, FakeSiteCollector.LIST + "/many" + number))
                        .toList();
            }
        };

        runner("team@jobs.example", true, many).run("all");
        entityManager.flush();
        entityManager.clear();

        assertThat(at("/many" + (total - 1)).getStatus()).isEqualTo(PostingStatus.OPEN);
        assertThat(at("/2").getStatus()).isEqualTo(PostingStatus.CLOSED);
    }

    private void crawlWithCategory(JobCategory category) {
        PostingCollector collector = new FakeSiteCollector() {
            @Override
            public List<PostingTask> list(CrawlSession session) {
                return List.of(() ->
                        new CollectedPosting("가나상사", "총무", null, null, null, FakeSiteCollector.LIST + "/1", category));
            }
        };
        runner("team@jobs.example", true, collector).run("all");
        entityManager.flush();
        entityManager.clear();
    }

    @Test
    @DisplayName("수집처가 알려 준 직무를 저장하고, 바뀌면 고친다")
    void savesJobCategory() {
        crawlWithCategory(JobCategory.HEALTHCARE);
        assertThat(at("/1").getJobCategory()).isEqualTo(JobCategory.HEALTHCARE);

        crawlWithCategory(JobCategory.CONSTRUCTION);

        assertThat(at("/1").getJobCategory()).isEqualTo(JobCategory.CONSTRUCTION);
        assertThat(count("updated")).isEqualTo(1);
    }

    @Test
    @DisplayName("수집처가 직무를 모르면 이미 있던 직무를 지우지 않는다")
    void keepsJobCategoryWhenUnknown() {
        crawlWithCategory(JobCategory.HEALTHCARE);

        crawlWithCategory(null);

        assertThat(at("/1").getJobCategory()).isEqualTo(JobCategory.HEALTHCARE);
    }

    private void markOrganized(String path) {
        entityManager
                .createQuery("update JobPosting p set p.requirementStatus = :done where p.id = :id")
                .setParameter("done", RequirementStatus.DONE)
                .setParameter("id", at(path).getId())
                .executeUpdate();
        entityManager.clear();
    }

    @ParameterizedTest
    @CsvSource(
            value = {"HEALTHCARE, null", "HEALTHCARE, CONSTRUCTION", "null, HEALTHCARE"},
            nullValues = "null")
    @DisplayName("직무만 달라진 공고는 요건을 다시 정리하지 않는다")
    void jobCategoryAloneDoesNotReorganize(JobCategory before, JobCategory after) {
        crawlWithCategory(before);
        markOrganized("/1");
        String hash = at("/1").getContentHash();

        crawlWithCategory(after);

        JobPosting posting = at("/1");
        assertThat(posting.getRequirementStatus()).isEqualTo(RequirementStatus.DONE);
        assertThat(posting.getContentHash()).isEqualTo(hash);
        assertThat(posting.getJobCategory()).isEqualTo(after == null ? before : after);
    }

    @Test
    @DisplayName("내려 달라고 한 회사의 공고는 저장하지 않는다")
    void blockedCompany() {
        posting("/1", "㈜내려달라고 한회사", "회계 담당자", "신입", "");

        crawl();

        assertThat(collected()).extracting(JobPosting::getTitle).containsExactly("영업 관리");
        assertThat(count("skipped")).isEqualTo(1);
    }

    @Test
    @DisplayName("도는 중에 다시 부르면 건너뛰고, 끝난 뒤에는 다시 돈다")
    void skipsWhileRunning(CapturedOutput output) {
        CrawlRunner[] runner = new CrawlRunner[1];
        AtomicInteger listed = new AtomicInteger();
        PostingCollector reentrant = new BrokenCollector() {
            @Override
            public List<PostingTask> list(CrawlSession session) {
                if (listed.incrementAndGet() == 1) {
                    runner[0].run("all");
                }
                return List.of();
            }
        };
        runner[0] = runner("team@jobs.example", true, reentrant);

        runner[0].run("all");
        assertThat(listed).hasValue(1);
        assertThat(output).contains("이미 수집 중");

        runner[0].run("all");
        assertThat(listed).hasValue(2);
    }

    private JobPosting at(String path) {
        return jobPostingRepository
                .findByOwnerUserIdIsNullAndSourceUrl(FakeSiteCollector.LIST + path)
                .orElseThrow();
    }

    @Test
    @DisplayName("#36: 주소 앞부분을 대문자로 적어도 수집한 링크와 같게 보고 마감한다")
    void comparesPrefixIgnoringCase() {
        crawl();
        list("/1");
        PostingCollector upper = new FakeSiteCollector() {
            @Override
            public String urlPrefix() {
                return "https://Jobs.Example/careers/";
            }
        };

        runner("team@jobs.example", true, upper).run("all");
        entityManager.flush();
        entityManager.clear();

        assertThat(at("/2").getStatus()).isEqualTo(PostingStatus.CLOSED);
        assertThat(skippedRemovals()).isZero();
    }

    @Test
    @DisplayName("#36: 마감일이 지나 먼저 닫힌 공고도 목록에서 사라지면 원문이 내려간 시각을 적는다")
    void marksClosedPostingRemoved() {
        posting("/2", "다라물산", "영업 관리", "신입", "2000-01-01");
        crawl();
        closer.closeExpired();
        list("/1");

        crawl();

        assertThat(at("/2").getStatus()).isEqualTo(PostingStatus.CLOSED);
        assertThat(at("/2").getSourceRemovedAt()).isNotNull();
        // 새로 닫은 것이 없으므로 숫자는 늘지 않는다.
        assertThat(count("removed")).isZero();
    }

    private double skippedRemovals() {
        return registry.find("crawl.removal.skipped").tag("collector", "fake-site").counters().stream()
                .mapToDouble(Counter::count)
                .sum();
    }

    @Test
    @DisplayName("끝까지 읽은 목록에서 안 보이는 공고만 마감하고 내용은 남긴다")
    void closesMissing() {
        crawl();
        jobPostingRepository.saveAndFlush(JobPosting.crawled(
                companyRepository.save(new Company("다른상사", null, null)),
                "https://jobs.example/other/1",
                new PostingContent("총무", null, null, null, null, null, null, null, "a".repeat(64))));
        list("/1");

        crawl();

        assertThat(at("/2").getStatus()).isEqualTo(PostingStatus.CLOSED);
        assertThat(at("/2").getSourceRemovedAt()).isNotNull();
        assertThat(at("/2").getTitle()).isEqualTo("영업 관리");
        assertThat(at("/1").getStatus()).isEqualTo(PostingStatus.OPEN);
        // 수집기의 주소 앞부분 밖에 있는 공고는 그대로 둔다.
        assertThat(jobPostingRepository
                        .findByOwnerUserIdIsNullAndSourceUrl("https://jobs.example/other/1")
                        .orElseThrow()
                        .getStatus())
                .isEqualTo(PostingStatus.OPEN);
        assertThat(count("removed")).isEqualTo(1);
        assertThat(skippedRemovals()).isZero();
    }

    private double skippedBecause(String reason) {
        return registry.counter("crawl.removal.skipped", "collector", "fake-site", "reason", reason)
                .count();
    }

    private void assertNothingClosedAfterSecondRun(String reason) {
        crawl();

        assertThat(at("/2").getStatus()).isEqualTo(PostingStatus.OPEN);
        assertThat(count("removed")).isZero();
        assertThat(skippedRemovals()).isEqualTo(1);
        assertThat(skippedBecause(reason)).isEqualTo(1);
    }

    @Test
    @DisplayName("공고 하나라도 실패하면 아무것도 마감하지 않는다")
    void keepsOpenWhenPostingFails() {
        crawl();
        list("/1", "/missing");

        assertNothingClosedAfterSecondRun("incomplete");
    }

    @Test
    @DisplayName("목록이 통째로 비면 아무것도 마감하지 않는다")
    void keepsOpenWhenListEmpty() {
        crawl();
        list();

        assertNothingClosedAfterSecondRun("empty_list");
    }

    @Test
    @DisplayName("상한에 잘려 다 읽지 못하면 아무것도 마감하지 않는다")
    void keepsOpenWhenTruncated() {
        crawl();
        list(Collections.nCopies(CrawlRunner.MAX_POSTINGS_PER_RUN + 1, "/1").toArray(String[]::new));

        assertNothingClosedAfterSecondRun("incomplete");
    }

    @Test
    @DisplayName("접속이 막혀 멈추면 아무것도 마감하지 않는다")
    void keepsOpenWhenBlocked() {
        crawl();
        list("/1");
        site.status("https://jobs.example/careers/1", 429);

        assertNothingClosedAfterSecondRun("error");
    }

    @Test
    @DisplayName("원문 링크가 수집기의 주소 앞부분 밖이면 아무것도 마감하지 않는다")
    void keepsOpenWhenPrefixDoesNotMatch() {
        crawl();
        PostingCollector wrong = new FakeSiteCollector() {
            @Override
            public String urlPrefix() {
                return "https://jobs.example/";
            }

            @Override
            public List<PostingTask> list(CrawlSession session) {
                return List.of(
                        () -> new CollectedPosting("가나상사", "총무", null, null, null, "https://elsewhere.example/1"));
            }
        };

        runner("team@jobs.example", true, wrong).run("all");
        entityManager.flush();
        entityManager.clear();

        assertThat(at("/2").getStatus()).isEqualTo(PostingStatus.OPEN);
        assertThat(skippedRemovals()).isEqualTo(1);
    }

    @Test
    @DisplayName("마감한 공고가 다시 보이면 되살린다. 내용이 그대로면 요건 정리 상태는 그대로다")
    void reopensWhenSeenAgain() {
        posting("/2", "다라물산", "영업 관리", "신입", "2099-12-31");
        crawl();
        entityManager
                .createQuery("update JobPosting p set p.requirementStatus = :done")
                .setParameter("done", RequirementStatus.DONE)
                .executeUpdate();
        list("/1");
        crawl();
        list("/1", "/2");

        crawl();

        assertThat(at("/2").getStatus()).isEqualTo(PostingStatus.OPEN);
        assertThat(at("/2").getSourceRemovedAt()).isNull();
        assertThat(at("/2").getRequirementStatus()).isEqualTo(RequirementStatus.DONE);
        assertThat(count("reopened")).isEqualTo(1);
    }

    @Test
    @DisplayName("마감일이 지나 닫은 공고의 마감일이 늘어나면 다시 연다")
    void reopensWhenDeadlineExtended() {
        posting("/2", "다라물산", "영업 관리", "신입", "2000-01-01");
        crawl();
        closer.closeExpired();
        posting("/2", "다라물산", "영업 관리", "신입", "2099-12-31");

        crawl();

        assertThat(at("/2").getStatus()).isEqualTo(PostingStatus.OPEN);
        assertThat(count("reopened")).isEqualTo(1);
        assertThat(count("updated")).isEqualTo(1);
    }

    @Test
    @DisplayName("다시 보여도 마감일이 지났으면 닫아 두고, 원문이 내려갔다는 표시만 지운다")
    void staysClosedWhenDeadlinePassed() {
        posting("/2", "다라물산", "영업 관리", "신입", "2000-01-01");
        crawl();
        list("/1");
        crawl();
        list("/1", "/2");

        crawl();

        assertThat(at("/2").getStatus()).isEqualTo(PostingStatus.CLOSED);
        assertThat(at("/2").getSourceRemovedAt()).isNull();
        assertThat(count("reopened")).isZero();
    }

    /** 설정에 없어 꺼져 있는 수집기. 주소 앞부분만 겹쳐 본다. */
    private static PostingCollector disabledWithPrefix(String prefix) {
        return new BrokenCollector() {
            @Override
            public String key() {
                return "disabled";
            }

            @Override
            public String urlPrefix() {
                return prefix;
            }
        };
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "https://jobs.example/careers/",
                "https://jobs.example/careers/kr/",
                "https://JOBS.example/Careers/kr/",
                "https://jobs.example/",
                "",
                " "
            })
    @DisplayName("꺼진 수집기라도 주소 앞부분이 겹치거나 비어 있으면 겹친 쪽은 마감하지 않는다")
    void keepsOpenWhenPrefixesOverlap(String otherPrefix, CapturedOutput output) {
        crawl();
        list("/1");

        runner("team@jobs.example", true, new FakeSiteCollector(), disabledWithPrefix(otherPrefix))
                .run("all");
        entityManager.flush();
        entityManager.clear();

        // 빈 값은 그 수집기 혼자만의 잘못이라 다른 수집기의 마감은 막지 않는다.
        boolean blank = otherPrefix.isBlank();
        assertThat(at("/2").getStatus()).isEqualTo(blank ? PostingStatus.CLOSED : PostingStatus.OPEN);
        assertThat(skippedRemovals()).isEqualTo(blank ? 0 : 1);
        assertThat(skippedBecause("prefix_overlap")).isEqualTo(blank ? 0 : 1);
        assertThat(output).contains("주소 앞부분").contains("disabled");
    }

    @Test
    @DisplayName("자기 주소 앞부분이 비어 있는 수집기는 아무것도 마감하지 않는다")
    void keepsOpenWhenOwnPrefixBlank() {
        crawl();
        list("/1");
        PostingCollector blank = new FakeSiteCollector() {
            @Override
            public String urlPrefix() {
                return "";
            }
        };

        runner("team@jobs.example", true, blank).run("all");
        entityManager.flush();
        entityManager.clear();

        assertThat(at("/2").getStatus()).isEqualTo(PostingStatus.OPEN);
        assertThat(skippedRemovals()).isEqualTo(1);
    }

    private void runOnce() {
        runner(registry, "all", "team@jobs.example", true, new FakeSiteCollector())
                .run((ApplicationArguments) null);
        entityManager.flush();
        entityManager.clear();
    }

    @Test
    @DisplayName("켤 때 한 번 수집해도 마감일이 지난 공고를 닫는다. 새 공고와 마감일이 당겨진 공고 모두")
    void runOnceClosesExpired() {
        crawl();
        list("/1", "/2", "/3");
        posting("/2", "다라물산", "영업 관리", "신입", "2000-01-01");
        posting("/3", "마바유통", "물류 담당자", "신입", "2000-01-01");

        runOnce();

        assertThat(at("/1").getStatus()).isEqualTo(PostingStatus.OPEN);
        assertThat(at("/2").getStatus()).isEqualTo(PostingStatus.CLOSED);
        assertThat(at("/3").getStatus()).isEqualTo(PostingStatus.CLOSED);
    }

    @Test
    @DisplayName("켤 때 도는 마감 처리가 실패해도 서버는 뜬다")
    void runOnceSurvivesCloseFailure(CapturedOutput output) {
        PostingCloser failing = mock(PostingCloser.class);
        doThrow(new IllegalStateException(BODY)).when(failing).closeExpired();
        CrawlProperties properties = new CrawlProperties("all", "", Map.of(), List.of(), List.of());

        new CrawlRunner(List.of(), properties, site, null, saver, failing, notifier, new CrawlMetrics(registry))
                .run((ApplicationArguments) null);

        assertThat(output).contains("마감 처리 실패").doesNotContain(BODY);
    }

    private static class BrokenCollector implements PostingCollector {

        @Override
        public String key() {
            return "broken";
        }

        @Override
        public Set<String> hosts() {
            return Set.of();
        }

        @Override
        public String urlPrefix() {
            return "https://broken.example/";
        }

        @Override
        public List<PostingTask> list(CrawlSession session) {
            throw new IllegalStateException(BODY);
        }
    }
}
