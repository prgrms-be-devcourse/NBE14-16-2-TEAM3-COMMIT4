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
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.json.JsonMapper;

/** 지어낸 응답으로 NHN 수집기를 끝까지 돌려 DB 를 본다. 실제 사이트는 부르지 않는다. */
@SpringBootTest
@ActiveProfiles("test")
@Import(TestcontainersConfiguration.class)
@Transactional
class NhnCollectorTest {

    private static final String API = "https://careers.nhn.com/v1/job-postings";
    private static final String LINK = "https://careers.nhn.com/recruits/";

    @Autowired
    private List<PostingCollector> collectors;

    @Autowired
    private CrawlProperties configured;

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

    NhnCollectorTest() {
        site.put("https://careers.nhn.com/robots.txt", 200, "text/plain", null, "User-agent: *\nAllow: /\n");
    }

    private static Map<String, Object> posting(int number) {
        Map<String, Object> posting = new LinkedHashMap<>();
        posting.put("id", String.valueOf(number));
        posting.put("corporation", Map.of("name", "NHN"));
        posting.put("name", "지어낸 직무 " + number);
        posting.put("finishYn", "N");
        posting.put("postingYn", "Y");
        posting.put("postingEndDatetime", "2999-12-31T23:59:00");
        posting.put("careerType", Map.of("name", "경력"));
        return posting;
    }

    private static Map<String, Object> posting(int number, String field, Object value) {
        Map<String, Object> posting = posting(number);
        posting.put(field, value);
        return posting;
    }

    private void page(int page, int total, List<Map<String, Object>> postings) {
        site.put(
                API + "?intensive-recruiting=&page=" + page + "&size=30",
                200,
                "application/json",
                null,
                json.writeValueAsString(
                        Map.of("result", postings, "paging", Map.of("totalSize", String.valueOf(total)))));
    }

    @SafeVarargs
    private void postings(Map<String, Object>... postings) {
        page(0, postings.length, Arrays.asList(postings));
    }

    private PostingCollector collector() {
        return collectors.stream()
                .filter(collector -> collector.key().equals("nhn"))
                .findFirst()
                .orElseThrow();
    }

    private void crawl() {
        CrawlProperties properties = new CrawlProperties(
                "", "team@jobs.example", Map.of("nhn", new CrawlProperties.Collector(true)), List.of(), List.of());
        new CrawlRunner(
                        List.of(collector()),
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

    private Map<String, PostingStatus> collected() {
        return jobPostingRepository.findAll().stream()
                .filter(posting -> posting.getSourceUrl().startsWith(LINK))
                .collect(Collectors.toMap(
                        posting -> posting.getSourceUrl().substring(LINK.length()), JobPosting::getStatus));
    }

    private JobPosting at(int number) {
        return jobPostingRepository
                .findByOwnerUserIdIsNullAndSourceUrl(LINK + number)
                .orElseThrow();
    }

    @Test
    @DisplayName("켜지 않으면 돌지 않는다")
    void isTurnedOffByDefault() {
        assertThat(configured.isEnabled(collector().key())).isFalse();
    }

    @Test
    @DisplayName("공고마다 적힌 회사 이름, 제목, 경력, 마감일, 원문 링크로 저장하고 본문은 비운다")
    void savesPostingsWithTheirCorporation() {
        postings(
                posting(1),
                posting(2, "corporation", Map.of("name", "NHN Cloud")),
                posting(3, "postingEndDatetime", "2099-03-04T23:59:00"),
                posting(4, "careerType", Map.of("name", "무관")));

        crawl();

        assertThat(at(1).getCompany().getName()).isEqualTo("NHN");
        assertThat(at(1).getTitle()).isEqualTo("지어낸 직무 1");
        assertThat(at(1).getExperience()).isEqualTo("경력");
        assertThat(at(1).getDeadline()).isNull();
        assertThat(at(1).getRegion()).isNull();
        assertThat(at(1).getDescription()).isNull();
        assertThat(at(2).getCompany().getName()).isEqualTo("NHN Cloud");
        assertThat(at(3).getDeadline()).isEqualTo(LocalDate.of(2099, 3, 4));
        assertThat(at(4).getExperience()).isEqualTo("경력 무관");
    }

    @Test
    @DisplayName("허용한 이름이 아닌 회사와 인재풀 글은 담지 않는다")
    void skipsOtherCorporationsAndTalentPool() {
        postings(posting(1), posting(2, "corporation", Map.of("name", "지어낸 계열사")), posting(3, "name", "지어낸 직무(인재풀)"));

        crawl();

        assertThat(collected()).containsOnlyKeys("1");
    }

    @Test
    @DisplayName("허용 목록에 없어 거른 공고는 있던 것을 마감하지 않고, 목록에서 사라진 공고만 마감한다")
    void keepsFilteredPostingsOpen() {
        postings(posting(1), posting(2), posting(3));
        crawl();
        crawl();
        assertThat(collected()).hasSize(3);

        postings(posting(1), posting(2, "corporation", Map.of("name", "지어낸 계열사")));
        crawl();

        assertThat(collected())
                .containsExactlyInAnyOrderEntriesOf(
                        Map.of("1", PostingStatus.OPEN, "2", PostingStatus.OPEN, "3", PostingStatus.CLOSED));
    }

    @Test
    @DisplayName("끝났다고 표시한 공고는 마감한다")
    void closesFinishedPosting() {
        postings(posting(1), posting(2));
        crawl();

        postings(posting(1), posting(2, "finishYn", "Y"));
        crawl();

        assertThat(collected())
                .containsExactlyInAnyOrderEntriesOf(Map.of("1", PostingStatus.OPEN, "2", PostingStatus.CLOSED));
    }

    @Test
    @DisplayName("쪽을 이어 읽는다")
    void readsEveryPage() {
        page(0, 2, List.of(posting(1)));
        page(1, 2, List.of(posting(2)));

        crawl();

        assertThat(collected()).containsOnlyKeys("1", "2");
    }

    @ParameterizedTest
    @CsvSource({"finishYn, X", "postingYn, ''", "name, ''", "id, ''", "corporation, ''"})
    @DisplayName("모르는 상태나 빠진 칸이 있으면 마감하지 않는다")
    void keepsPostingsWhenShapeChanged(String field, String value) {
        postings(posting(1), posting(2));
        crawl();

        postings(posting(1, field, value));
        crawl();

        assertThat(collected().values()).containsOnly(PostingStatus.OPEN).hasSize(2);
    }

    @Test
    @DisplayName("전체 건수만큼 받지 못하면 마감하지 않는다")
    void keepsPostingsWhenListIsShort() {
        postings(posting(1), posting(2));
        crawl();

        page(0, 2, List.of(posting(1)));
        page(1, 2, List.of());
        crawl();

        assertThat(collected().values()).containsOnly(PostingStatus.OPEN).hasSize(2);
    }

    @Test
    @DisplayName("원문은 항목의 제목과 글만 읽고 바닥글은 읽지 않는다")
    void readsContentsWithoutFooter() {
        site.put(
                API + "/1",
                200,
                "application/json",
                null,
                json.writeValueAsString(Map.of(
                        "result",
                        Map.of(
                                "jobPostingContentsItems",
                                List.of(Map.of(
                                        "title",
                                        "지어낸 자격 요건",
                                        "contentsTypeEnum",
                                        "LIST",
                                        "contents",
                                        List.of("지어낸 조건 하나", "지어낸 조건 둘"),
                                        "footer",
                                        "지어낸 바닥글"))))));
        CrawlSession session = new CrawlSession(
                site, new RequestThrottle(() -> 0L, duration -> {}), collector().hosts(), "team");

        assertThat(collector().readsBody()).isTrue();
        assertThat(collector().readBody(session, LINK + 1)).contains("지어낸 자격 요건\n- 지어낸 조건 하나\n- 지어낸 조건 둘");
        assertThat(collector().readBody(session, "https://jobs.example/1")).isEmpty();
    }

    @Test
    @DisplayName("인재풀이라는 말 뒤에 직무가 이어지는 채용 공고는 저장하고 마감하지 않는다")
    void keepsRecruitingPostingAboutTalentPool() {
        postings(posting(1), posting(2));
        crawl();

        postings(posting(1, "name", "지어낸 인재풀 운영 담당"), posting(2));
        crawl();

        assertThat(at(1).getStatus()).isEqualTo(PostingStatus.OPEN);
        assertThat(at(1).getTitle()).isEqualTo("지어낸 인재풀 운영 담당");
    }

    @Test
    @DisplayName("제목과 경력의 메일 주소와 전화번호는 저장하지 않는다")
    void removesContactsBeforeSaving() {
        postings(
                posting(1, "name", "지어낸 직무 (문의: jobs@example.com)"),
                posting(2, "careerType", Map.of("name", "경력 010-1234-5678")));

        crawl();

        assertThat(at(1).getTitle()).isEqualTo("지어낸 직무");
        assertThat(at(2).getExperience()).isEqualTo("경력");
    }
}
