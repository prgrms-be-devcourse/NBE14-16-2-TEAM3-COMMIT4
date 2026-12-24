package com.back.domain.posting.crawl;

import static org.assertj.core.api.Assertions.assertThat;

import com.back.domain.posting.entity.JobPosting;
import com.back.domain.posting.entity.PostingStatus;
import com.back.domain.posting.repository.JobPostingRepository;
import com.back.support.TestcontainersConfiguration;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import jakarta.persistence.EntityManager;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.json.JsonMapper;

/** 지어낸 응답으로 레버 수집기를 끝까지 돌려 DB 와 로그를 본다. 실제 API 는 부르지 않는다. */
@SpringBootTest
@ActiveProfiles("test")
@Import(TestcontainersConfiguration.class)
@ExtendWith(OutputCaptureExtension.class)
@Transactional
class LeverCollectorTest {

    private static final String PREFIX = "https://jobs.lever.co/madeup/";
    private static final String SECRET = "본문표시글 담당자 010-0000-0000";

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

    LeverCollectorTest() {
        site.put("https://api.lever.co/robots.txt", 200, "text/plain", null, "User-agent: *\nAllow: /\n");
    }

    private static Map<String, Object> job(int id, String country, String... locations) {
        Map<String, Object> job = new LinkedHashMap<>();
        job.put("id", "id-" + id);
        job.put("text", "지어낸 직무 " + id);
        job.put("country", country);
        job.put("categories", Map.of("location", locations[0], "allLocations", Arrays.asList(locations)));
        job.put("hostedUrl", PREFIX + id);
        job.put("description", SECRET);
        job.put("descriptionPlain", SECRET);
        job.put("lists", List.of(Map.of("content", SECRET)));
        job.put("additional", SECRET);
        return job;
    }

    private static List<Map<String, Object>> seoul(int from, int to) {
        return new ArrayList<>(IntStream.rangeClosed(from, to)
                .mapToObj(id -> job(id, "KR", "Seoul"))
                .toList());
    }

    private void page(int skip, List<Map<String, Object>> jobs) {
        site.put(
                "https://api.lever.co/v0/postings/madeup?mode=json&limit=50&skip=" + skip,
                200,
                "application/json",
                null,
                json.writeValueAsString(jobs));
    }

    private void crawl() {
        CrawlProperties properties = new CrawlProperties(
                "",
                "team@jobs.example",
                Map.of("lever-madeup", new CrawlProperties.Collector(true)),
                List.of(),
                List.of());
        new CrawlRunner(
                        List.of(new LeverCollector("madeup", "지어낸회사", PREFIX, json)),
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
                .filter(posting -> posting.getSourceUrl().startsWith(PREFIX))
                .collect(Collectors.toMap(
                        posting -> posting.getSourceUrl().substring(PREFIX.length()), JobPosting::getStatus));
    }

    @Test
    @DisplayName("나라 칸이 한국이거나 근무지에 한국 지명이 있는 공고만 저장한다. 본문은 남지 않는다")
    void savesKoreanPostings(CapturedOutput output) {
        page(
                0,
                List.of(
                        job(1, "KR", "Gangnam District, Seoul"),
                        job(2, "JP", "Tokyo"),
                        job(3, null, "Seoul"),
                        job(4, "US", "New York", "Seoul, South Korea"),
                        job(5, "KR", "Head Office"),
                        job(6, null, "Hong Kong")));

        crawl();

        assertThat(collected()).containsOnlyKeys("1", "3", "4", "5");
        JobPosting posting = jobPostingRepository
                .findByOwnerUserIdIsNullAndSourceUrl(PREFIX + 1)
                .orElseThrow();
        assertThat(posting.getTitle()).isEqualTo("지어낸 직무 1");
        assertThat(posting.getCompany().getName()).isEqualTo("지어낸회사");
        assertThat(posting.getRegion().getName()).isEqualTo("서울");
        assertThat(posting.getDeadline()).isNull();
        assertThat(posting.getDescription()).isNull();
        // 나라 칸이 다른 나라인 공고의 근무지는 적지 않는다.
        assertThat(output.getAll()).contains("kinds=1 hidden=0 locations=[Hong Kong]");
        assertThat(output.getAll()).contains("수집 끝").doesNotContain("본문표시글");
    }

    @Test
    @DisplayName("목록을 온전히 읽었는데 한국 공고만 없으면 남은 공고를 마감한다")
    void closesWhenNoKoreanPostingIsLeft() {
        page(0, seoul(1, 1));
        crawl();

        page(0, List.of(job(2, "JP", "Tokyo")));
        crawl();

        assertThat(collected()).containsExactlyEntriesOf(Map.of("1", PostingStatus.CLOSED));
    }

    @Test
    @DisplayName("근무지 이름만 바뀐 공고는 열린 채 두고, 회사 목록에서 주소가 사라진 공고만 마감한다")
    void keepsPostingStillInCompanyList() {
        page(0, seoul(1, 2));
        crawl();

        page(0, List.of(job(1, null, "Yeouido")));
        crawl();

        assertThat(collected())
                .containsExactlyInAnyOrderEntriesOf(Map.of("1", PostingStatus.OPEN, "2", PostingStatus.CLOSED));
    }

    @Test
    @DisplayName("다른 나라 공고의 링크가 틀리면 마감하지 않는다")
    void keepsOpenWhenForeignLinkIsBroken() {
        page(0, seoul(1, 1));
        crawl();

        Map<String, Object> foreign = job(2, "JP", "Tokyo");
        foreign.put("hostedUrl", "");
        page(0, List.of(foreign));
        crawl();

        assertThat(collected()).containsExactlyEntriesOf(Map.of("1", PostingStatus.OPEN));
    }

    @Test
    @DisplayName("여러 쪽을 한 건씩 겹쳐 끝까지 읽고, 사라진 공고를 마감한다")
    void readsEveryPage() {
        page(0, seoul(1, 50));
        page(49, seoul(50, 60));
        crawl();
        assertThat(collected()).hasSize(60);

        List<Map<String, Object>> second = seoul(50, 60);
        second.removeIf(job -> job.get("id").equals("id-55"));
        page(49, second);
        crawl();

        assertThat(collected()).containsEntry("55", PostingStatus.CLOSED).containsEntry("60", PostingStatus.OPEN);
    }

    @Test
    @DisplayName("읽는 사이에 앞 공고가 빠져 목록이 밀리면 마감하지 않는다")
    void keepsOpenWhenListShiftsWhilePaging() {
        page(0, seoul(1, 50));
        page(49, seoul(50, 52));
        crawl();

        // 첫 쪽을 받은 뒤 하나가 빠지면 51번이 앞 쪽 자리로 밀려 어느 쪽에도 안 보일 수 있다.
        page(49, seoul(52, 52));
        crawl();

        assertThat(collected()).containsEntry("51", PostingStatus.OPEN);
    }

    @Test
    @DisplayName("다음 쪽을 못 읽거나 목록이 아니면 마감하지 않는다")
    void keepsOpenWhenPageFails() {
        page(0, seoul(1, 50));
        page(49, seoul(50, 52));
        crawl();

        site.status("https://api.lever.co/v0/postings/madeup?mode=json&limit=50&skip=49", 500);
        crawl();
        site.put(
                "https://api.lever.co/v0/postings/madeup?mode=json&limit=50&skip=0",
                200,
                "application/json",
                null,
                "{\"ok\":false}");
        crawl();

        assertThat(collected()).containsEntry("51", PostingStatus.OPEN);
    }

    @Test
    @DisplayName("번호가 없는 공고가 있으면 마감하지 않는다")
    void keepsOpenWhenIdIsMissing() {
        page(0, seoul(1, 2));
        crawl();

        Map<String, Object> withoutId = job(1, "KR", "Seoul");
        withoutId.remove("id");
        page(0, List.of(withoutId));
        crawl();

        assertThat(collected()).containsEntry("2", PostingStatus.OPEN);
    }

    @Test
    @DisplayName("나라 칸과 근무지가 모두 없는 공고가 있으면 마감을 미룬다")
    void keepsOpenWhenLocationIsMissing() {
        page(0, seoul(1, 2));
        crawl();

        List<Map<String, Object>> second = seoul(1, 2);
        second.get(1).remove("country");
        second.get(1).remove("categories");
        page(0, second);
        crawl();

        assertThat(collected()).containsEntry("2", PostingStatus.OPEN);
    }

    @Test
    @DisplayName("한 쪽에 같은 공고가 두 번 오면 마감하지 않는다")
    void keepsOpenWhenPostingIsRepeated() {
        page(0, seoul(1, 2));
        crawl();

        page(0, List.of(job(1, "KR", "Seoul"), job(1, "KR", "Seoul")));
        crawl();

        assertThat(collected()).containsEntry("2", PostingStatus.OPEN);
    }

    @Test
    @DisplayName("겹쳐 받은 자리가 아닌 곳에서 같은 공고가 다시 오면 마감하지 않는다")
    void keepsOpenWhenPostingIsRepeatedAcrossPages() {
        page(0, seoul(1, 50));
        page(49, seoul(50, 52));
        crawl();

        page(49, List.of(job(50, "KR", "Seoul"), job(10, "KR", "Seoul"), job(52, "KR", "Seoul")));
        crawl();

        assertThat(collected()).containsEntry("51", PostingStatus.OPEN);
    }

    @ParameterizedTest
    @DisplayName("이 회사의 주소가 아닌 링크는 저장하지 않고, 그 회차는 마감하지 않는다")
    @ValueSource(
            strings = {
                "https://evil.example/madeup/9",
                "https://jobs.lever.co/othercompany/9",
                "https://jobs.lever.co/madeup/../othercompany/9",
                "https://jobs.lever.co/madeup/%2e%2e/othercompany/9"
            })
    void rejectsForeignLink(String link) {
        page(0, seoul(1, 2));
        crawl();
        long before = jobPostingRepository.count();

        Map<String, Object> foreign = job(9, "KR", "Seoul");
        foreign.put("hostedUrl", link);
        page(0, List.of(job(1, "KR", "Seoul"), foreign));
        crawl();

        assertThat(jobPostingRepository.count()).isEqualTo(before);
        assertThat(collected()).containsEntry("2", PostingStatus.OPEN);
    }

    @Test
    @DisplayName("나라 칸이 글자가 아니면 다른 나라로 보지 않고 마감을 미룬다")
    void keepsOpenWhenCountryIsNotText() {
        page(0, seoul(1, 2));
        crawl();

        List<Map<String, Object>> second = seoul(1, 2);
        second.get(1).put("country", false);
        second.get(1).remove("categories");
        page(0, second);
        crawl();

        assertThat(collected()).containsEntry("2", PostingStatus.OPEN);
    }

    @Test
    @DisplayName("근무지 목록이 배열이 아니면 마감을 미룬다")
    void keepsOpenWhenAllLocationsIsNotArray() {
        page(0, seoul(1, 2));
        crawl();

        List<Map<String, Object>> second = seoul(1, 2);
        second.get(1).remove("country");
        second.get(1).put("categories", Map.of("location", "Head Office", "allLocations", false));
        page(0, second);
        crawl();

        assertThat(collected()).containsEntry("2", PostingStatus.OPEN);
    }
}
