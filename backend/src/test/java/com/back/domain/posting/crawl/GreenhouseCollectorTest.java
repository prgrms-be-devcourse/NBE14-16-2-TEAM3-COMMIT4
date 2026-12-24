package com.back.domain.posting.crawl;

import static org.assertj.core.api.Assertions.assertThat;

import com.back.domain.posting.entity.JobPosting;
import com.back.domain.posting.entity.PostingStatus;
import com.back.domain.posting.repository.JobPostingRepository;
import com.back.support.TestcontainersConfiguration;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import jakarta.persistence.EntityManager;
import java.time.LocalDate;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.json.JsonMapper;

/** 지어낸 응답으로 그린하우스 수집기를 끝까지 돌려 DB 와 로그를 본다. 실제 API 는 부르지 않는다. */
@SpringBootTest
@ActiveProfiles("test")
@Import(TestcontainersConfiguration.class)
@ExtendWith(OutputCaptureExtension.class)
@Transactional
class GreenhouseCollectorTest {

    private static final String LIST = "https://boards-api.greenhouse.io/v1/boards/madeup/jobs";
    private static final String PREFIX = "https://careers.madeup.example?gh_jid=";
    /** 담당자 정보 자리에 넣는 지어낸 글. 어디에도 남으면 안 된다. */
    private static final String SECRET = "담당자표시글 010-0000-0000";

    @Autowired
    private PostingSaver saver;

    @Autowired
    private PostingCloser closer;

    @Autowired
    private PostingChangeNotifier notifier;

    @Autowired
    private JobPostingRepository jobPostingRepository;

    @Autowired
    private EntityManager entityManager;

    private final FakeSite site = new FakeSite();
    private final JsonMapper json = JsonMapper.builder().build();

    GreenhouseCollectorTest() {
        site.put("https://boards-api.greenhouse.io/robots.txt", 200, "text/plain", null, "User-agent: *\nDisallow:\n");
    }

    private static Map<String, Object> job(int id, String location) {
        Map<String, Object> job = new LinkedHashMap<>();
        job.put("id", id);
        job.put("title", "지어낸 직무 " + id);
        job.put("location", Map.of("name", location));
        job.put("absolute_url", PREFIX + id);
        job.put("application_deadline", null);
        job.put("content", SECRET);
        job.put("metadata", List.of(Map.of("name", "Recruiter", "value", SECRET)));
        return job;
    }

    private void list(Object total, List<Map<String, Object>> jobs) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("jobs", jobs);
        body.put("meta", Map.of("total", total));
        site.put(LIST, 200, "application/json", null, json.writeValueAsString(body));
    }

    @SafeVarargs
    private void jobs(Map<String, Object>... jobs) {
        list(jobs.length, Arrays.asList(jobs));
    }

    private void crawl() {
        CrawlProperties properties = new CrawlProperties(
                "",
                "team@jobs.example",
                Map.of("greenhouse-madeup", new CrawlProperties.Collector(true)),
                List.of(),
                List.of());
        new CrawlRunner(
                        List.of(new GreenhouseCollector("madeup", "지어낸회사", PREFIX, json)),
                        properties,
                        site,
                        new RequestThrottle(() -> 0L, duration -> {}),
                        saver,
                        closer,
                        notifier,
                        new CrawlMetrics(new SimpleMeterRegistry()))
                .run("all");
        entityManager.flush();
        entityManager.clear();
    }

    private JobPosting at(int id) {
        return jobPostingRepository
                .findByOwnerUserIdIsNullAndSourceUrl(PREFIX + id)
                .orElseThrow();
    }

    private Map<String, PostingStatus> collected() {
        return jobPostingRepository.findAll().stream()
                .filter(posting -> posting.getSourceUrl().startsWith(PREFIX))
                .collect(Collectors.toMap(
                        posting -> posting.getSourceUrl().substring(PREFIX.length()), JobPosting::getStatus));
    }

    @Test
    @DisplayName("한국 근무지의 공고만 회사, 제목, 지역, 마감일, 원문 링크로 저장한다")
    void savesKoreanPostings() {
        Map<String, Object> first = job(1, "SEOUL");
        first.put("application_deadline", "2099-03-31T23:00:00-05:00");
        jobs(first, job(2, "Tokyo, Japan"), job(3, "Pangyo, Korea"), job(4, "Menlo Park; Seoul, Korea"));

        crawl();

        assertThat(collected()).containsOnlyKeys("1", "3", "4");
        JobPosting posting = at(1);
        assertThat(posting.getCompany().getName()).isEqualTo("지어낸회사");
        assertThat(posting.getTitle()).isEqualTo("지어낸 직무 1");
        assertThat(posting.getRegion().getName()).isEqualTo("서울");
        // 상대 시간대의 밤 11시는 한국에서는 다음 날이다.
        assertThat(posting.getDeadline()).isEqualTo(LocalDate.of(2099, 4, 1));
        assertThat(posting.getExperience()).isNull();
        assertThat(posting.getDescription()).isNull();
        assertThat(at(3).getDeadline()).isNull();
    }

    @ParameterizedTest(name = "{0} → {1}")
    @DisplayName("지역은 한 곳으로 모일 때만 채운다")
    @CsvSource(
            delimiter = '|',
            value = {
                "Seoul, Seoul, South Korea|서울",
                "Pangyo, Korea|경기",
                "Dongtan, Hwaseong, South Korea|경기",
                "Busan, Korea|부산",
                "대한민국 서울|서울",
                "Hwaseong(Dongtan), South Korea / Seoul, South Korea|",
                "South Korea|"
            })
    void region(String location, String region) {
        jobs(job(1, location));

        crawl();

        assertThat(at(1).getRegion() == null ? null : at(1).getRegion().getName())
                .isEqualTo(region);
    }

    @Test
    @DisplayName("두 번 돌려도 늘지 않고, 목록에서 사라진 공고는 마감한다")
    void closesMissing() {
        jobs(job(1, "Seoul"), job(2, "Seoul"));
        crawl();
        crawl();
        assertThat(collected()).containsOnlyKeys("1", "2");

        jobs(job(1, "Seoul"));
        crawl();

        assertThat(at(1).getStatus()).isEqualTo(PostingStatus.OPEN);
        assertThat(at(2).getStatus()).isEqualTo(PostingStatus.CLOSED);
    }

    @ParameterizedTest
    @DisplayName("총 개수가 받은 수와 다르거나 목록이 통째로 비면 마감하지 않는다")
    @CsvSource({"2, 1", "0, 1", "one, 1", "0, 0"})
    void keepsOpenWhenListIsNotWhole(String total, int received) {
        jobs(job(1, "Seoul"), job(2, "Seoul"));
        crawl();

        list(
                total.equals("one") ? total : Integer.parseInt(total),
                received == 0 ? List.of() : List.of(job(1, "Seoul")));
        crawl();

        assertThat(at(2).getStatus()).isEqualTo(PostingStatus.OPEN);
    }

    @Test
    @DisplayName("목록을 온전히 읽었는데 한국 공고만 없으면 남은 공고를 마감한다")
    void closesWhenNoKoreanPostingIsLeft() {
        jobs(job(1, "Seoul"), job(2, "Seoul"));
        crawl();

        jobs(job(3, "Tokyo, Japan"));
        crawl();

        assertThat(collected())
                .containsExactlyInAnyOrderEntriesOf(Map.of("1", PostingStatus.CLOSED, "2", PostingStatus.CLOSED));
    }

    @Test
    @DisplayName("근무지 이름만 바뀐 공고는 열린 채 두고, 회사 목록에서 주소가 사라진 공고만 마감한다")
    void keepsPostingStillInCompanyList() {
        jobs(job(1, "Seoul"), job(2, "Seoul"));
        crawl();

        jobs(job(1, "Yeouido"), job(3, "Tokyo, Japan"));
        crawl();

        assertThat(collected())
                .containsExactlyInAnyOrderEntriesOf(Map.of("1", PostingStatus.OPEN, "2", PostingStatus.CLOSED));
    }

    @ParameterizedTest(name = "{0}")
    @DisplayName("한국 공고가 없어 보여도 목록이 온전하지 않거나 읽지 못하면 마감하지 않는다")
    @ValueSource(strings = {"total", "repeated", "unknownLocation", "noLink", "otherLink", "failed"})
    void keepsOpenWhenForeignOnlyListIsNotWhole(String broken) {
        jobs(job(1, "Seoul"));
        crawl();

        Map<String, Object> foreign = job(3, "Tokyo, Japan");
        switch (broken) {
            case "total" -> list(2, List.of(foreign));
            case "repeated" -> jobs(foreign, foreign);
            case "unknownLocation" -> jobs(foreign, job(4, ""));
            case "noLink" -> {
                foreign.remove("absolute_url");
                jobs(foreign);
            }
            case "otherLink" -> {
                foreign.put("absolute_url", "https://evil.example?gh_jid=3");
                jobs(foreign);
            }
            default -> site.status(LIST, 500);
        }
        crawl();

        assertThat(at(1).getStatus()).isEqualTo(PostingStatus.OPEN);
    }

    @Test
    @DisplayName("한국으로 알아보지 못해 뺀 근무지를 회차마다 한 번, 겹치지 않게 로그에 남긴다")
    void logsDroppedLocations(CapturedOutput output) {
        jobs(job(1, "Yeouido"), job(2, "Yeouido"), job(3, "Tokyo,\nJapan"), job(4, "Seoul"));

        crawl();

        assertThat(output.getAll()).containsOnlyOnce("kinds=2 hidden=0 locations=[Tokyo, Japan | Yeouido]");
    }

    @ParameterizedTest(name = "{0}")
    @DisplayName("연락처, 주소가 섞였거나 지명치고 긴 근무지는 원문 없이 건수만 남긴다")
    @ValueSource(
            strings = {
                "Remote 담당자 someone@example.org",
                "Remote ＠gildong",
                "Remote 010-0000-0000",
                "Remote +82 (10) 0000 0000",
                "Apply https://apply.example/x",
                "Remote www.example",
                "Remote open.example.com/abc",
                "Remote 담당자 홍길동",
                "Remote 문의 홍길동",
                "Remote 연락 홍길동",
                "Remote Contact Gildong",
                "Remote RECRUITER Gildong",
                "Remote. Please contact our recruiter Gildong Hong before you apply"
            })
    void hidesUnsafeLocations(String location, CapturedOutput output) {
        jobs(job(1, location), job(2, "Washington D.C., USA"));

        crawl();

        assertThat(output.getAll())
                .contains("kinds=1 hidden=1 locations=[Washington D.C., USA]")
                .doesNotContain(location.substring(7));
    }

    @Test
    @DisplayName("목록 모양이 아니면 마감하지 않는다")
    void keepsOpenWhenShapeIsUnknown() {
        jobs(job(1, "Seoul"));
        crawl();

        site.put(LIST, 200, "application/json", null, "{\"error\":\"" + SECRET + "\"}");
        crawl();

        assertThat(at(1).getStatus()).isEqualTo(PostingStatus.OPEN);
    }

    @Test
    @DisplayName("본문과 담당자 글은 DB 에도 로그에도 남지 않는다")
    void keepsNoText(CapturedOutput output) {
        Map<String, Object> untitled = job(2, "Seoul");
        untitled.put("title", "");
        jobs(job(1, "Seoul"), untitled);
        crawl();
        site.put(LIST, 200, "application/json", null, "{" + SECRET);
        crawl();

        assertThat(collected()).containsOnlyKeys("1");
        assertThat(at(1).getDescription()).isNull();
        assertThat(at(1).getTitle()).doesNotContain(SECRET);
        assertThat(output.getAll()).contains("수집 끝").doesNotContain("담당자표시글");
    }

    @Test
    @DisplayName("robots.txt 가 막으면 목록을 요청하지 않는다")
    void respectsRobots() {
        site.put(
                "https://boards-api.greenhouse.io/robots.txt", 200, "text/plain", null, "User-agent: *\nDisallow: /\n");
        jobs(job(1, "Seoul"));

        crawl();

        assertThat(site.requested).containsExactly("https://boards-api.greenhouse.io/robots.txt");
    }

    @Test
    @DisplayName("근무지를 알 수 없는 공고가 있으면 해외로 보지 않고 마감을 미룬다")
    void keepsOpenWhenLocationIsMissing() {
        jobs(job(1, "Seoul"), job(2, "Seoul"));
        crawl();

        Map<String, Object> changed = job(1, "Seoul");
        changed.put("title", "바뀐 직무");
        Map<String, Object> unknown = job(2, "Seoul");
        unknown.put("location", Map.of());
        jobs(changed, unknown);
        crawl();

        assertThat(at(1).getTitle()).isEqualTo("바뀐 직무");
        assertThat(at(2).getStatus()).isEqualTo(PostingStatus.OPEN);
    }

    @Test
    @DisplayName("같은 공고가 두 번 와서 총 개수가 맞아 보여도 마감하지 않는다")
    void keepsOpenWhenPostingIsRepeated() {
        jobs(job(1, "Seoul"), job(2, "Seoul"));
        crawl();

        jobs(job(1, "Seoul"), job(1, "Seoul"));
        crawl();

        assertThat(at(2).getStatus()).isEqualTo(PostingStatus.OPEN);
    }

    @ParameterizedTest
    @DisplayName("이 회사의 주소가 아닌 링크는 저장하지 않고, 그 회차는 마감하지 않는다")
    @ValueSource(
            strings = {
                "https://evil.example?gh_jid=9",
                "https://careers.madeup.example.evil.example?gh_jid=9",
                "https://careers.madeup.example/other?gh_jid=9",
                "http://careers.madeup.example?gh_jid=9"
            })
    void rejectsForeignLink(String link) {
        jobs(job(1, "Seoul"), job(2, "Seoul"));
        crawl();
        long before = jobPostingRepository.count();

        Map<String, Object> foreign = job(9, "Seoul");
        foreign.put("absolute_url", link);
        jobs(job(1, "Seoul"), foreign);
        crawl();

        assertThat(jobPostingRepository.count()).isEqualTo(before);
        assertThat(at(2).getStatus()).isEqualTo(PostingStatus.OPEN);
    }

    @ParameterizedTest(name = "{0}")
    @DisplayName("광역시·도 이름만 적힌 근무지도 한국으로 본다")
    @CsvSource(
            delimiter = '|',
            value = {
                "광주광역시|전남광주",
                "Gwangju|전남광주",
                "Gangwon-do|강원",
                "충청북도|충북",
                "Chungcheongnam-do|충남",
                "전북특별자치도|전북",
                "North Gyeongsang|경북",
                "경남|경남",
                "Pyongyang, North Korea; Seoul|서울",
                "창원|경남",
                "Changwon|경남"
            })
    void provinces(String location, String region) {
        jobs(job(1, location));

        crawl();

        assertThat(at(1).getRegion().getName()).isEqualTo(region);
    }

    @Test
    @DisplayName("북한 근무지는 한국으로 보지 않는다")
    void skipsNorthKorea() {
        jobs(job(1, "Pyongyang, North Korea"), job(2, "Seoul"));

        crawl();

        assertThat(collected()).containsOnlyKeys("2");
    }

    @Test
    @DisplayName("근무지가 글자가 아니면 해외로 보지 않고 마감을 미룬다")
    void keepsOpenWhenLocationIsNotText() {
        jobs(job(1, "Seoul"), job(2, "Seoul"));
        crawl();

        Map<String, Object> broken = job(2, "Seoul");
        broken.put("location", Map.of("name", 123));
        jobs(job(1, "Seoul"), broken);
        crawl();

        assertThat(at(2).getStatus()).isEqualTo(PostingStatus.OPEN);
    }
}
