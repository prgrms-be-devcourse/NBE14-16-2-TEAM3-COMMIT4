package com.back.domain.posting.crawl;

import static org.assertj.core.api.Assertions.assertThat;

import com.back.domain.posting.entity.JobPosting;
import com.back.domain.posting.entity.PostingStatus;
import com.back.domain.posting.repository.JobPostingRepository;
import com.back.domain.reference.entity.JobCategory;
import com.back.support.TestcontainersConfiguration;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import jakarta.persistence.EntityManager;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.IntStream;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.json.JsonMapper;

/** 지어낸 응답으로 서울교육일자리포털 수집기를 끝까지 돌려 DB, 숫자, 로그를 본다. 실제 API 는 부르지 않는다. */
@SpringBootTest
@ActiveProfiles("test")
@Import(TestcontainersConfiguration.class)
@ExtendWith(OutputCaptureExtension.class)
@Transactional
class SeoulEducationJobsCollectorTest {

    private static final String SERVICE_KEY = "made-up+key/=";
    private static final String PREFIX = "https://work.sen.go.kr/work/search/recInfo/BD_selectRecDetail.do?q_rcrtSn=";
    /** 읽지 않는 칸에 넣는 지어낸 글. 어디에도 남으면 안 된다. */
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
    private final SimpleMeterRegistry registry = new SimpleMeterRegistry();
    private final JsonMapper json = JsonMapper.builder().build();

    private static String url(int page) {
        return "https://apis.data.go.kr/7011321/SeoulEducationJobPortal/getJobInfo?serviceKey=made-up%2Bkey%2F%3D"
                + "&sort=deadline&numOfRows=100&pageNo=" + page;
    }

    private static Map<String, Object> item(int number) {
        Map<String, Object> item = new LinkedHashMap<>();
        item.put("rcrtSn", number);
        item.put("title", "지어낸 채용 " + number);
        item.put("institutionName", "지어낸초등학교");
        item.put("areaName", "송파구");
        item.put("statusName", "진행중");
        item.put("receiptEndAt", "2099-12-31T18:00:00+09:00");
        item.put("detailPath", PREFIX + number);
        item.put("jobCategories", List.of(category("계약제교원 ＞ 기간제교원 ＞ 중등교원(중,고)")));
        return item;
    }

    private static Map<String, Object> category(String name) {
        return Map.of("categoryName", name);
    }

    private void page(int page, int totalCount, List<Map<String, Object>> items) {
        Map<String, Object> body = Map.of("totalCount", totalCount, "items", Map.of("item", items));
        Map<String, Object> response = Map.of("header", Map.of("resultCode", "00"), "body", body);
        site.put(url(page), 200, "application/json", null, json.writeValueAsString(Map.of("response", response)));
    }

    @SafeVarargs
    private void items(Map<String, Object>... items) {
        page(1, items.length, List.of(items));
    }

    private static List<Map<String, Object>> range(int from, int to) {
        return IntStream.rangeClosed(from, to)
                .mapToObj(SeoulEducationJobsCollectorTest::item)
                .toList();
    }

    private CrawlRunner runner(String serviceKey) {
        CrawlProperties properties = new CrawlProperties(
                "",
                "team@jobs.example",
                Map.of("seoul-edu-jobs", new CrawlProperties.Collector(true)),
                List.of(),
                List.of());
        return new CrawlRunner(
                List.of(new SeoulEducationJobsCollector(serviceKey, json)),
                properties,
                site,
                new RequestThrottle(() -> 0L, duration -> {}),
                saver,
                closer,
                notifier,
                new CrawlMetrics(registry));
    }

    private void crawl() {
        runner(SERVICE_KEY).run("all");
        entityManager.flush();
        entityManager.clear();
    }

    private JobPosting at(int number) {
        return jobPostingRepository
                .findByOwnerUserIdIsNullAndSourceUrl(PREFIX + number)
                .orElseThrow();
    }

    private List<JobPosting> collected() {
        return jobPostingRepository.findAll().stream()
                .filter(posting -> posting.getSourceUrl().startsWith(PREFIX))
                .toList();
    }

    private double runs(String outcome) {
        return registry.counter("crawl.runs", "collector", "seoul-edu-jobs", "outcome", outcome)
                .count();
    }

    @Test
    @DisplayName("키가 없으면 켜 두어도 아무것도 요청하지 않는다")
    void doesNotRunWithoutKey(CapturedOutput output) {
        runner(" ").run("all");

        assertThat(site.requested).isEmpty();
        assertThat(runs("success") + runs("failed") + runs("blocked")).isZero();
        assertThat(output).contains("seoul-edu-jobs").contains("돌지 않");
    }

    @Test
    @DisplayName("여러 쪽을 끝까지 읽어 100건 넘게 사실 값을 저장한다. robots.txt 는 읽지 않는다")
    void readsEveryPage() {
        page(1, 101, range(1, 100));
        page(2, 101, range(101, 101));

        crawl();

        assertThat(collected()).hasSize(101);
        assertThat(site.requested).containsExactly(url(1), url(2));
        JobPosting posting = at(101);
        assertThat(posting.getCompany().getName()).isEqualTo("지어낸초등학교");
        assertThat(posting.getTitle()).isEqualTo("지어낸 채용 101");
        assertThat(posting.getDeadline()).isEqualTo(LocalDate.of(2099, 12, 31));
        assertThat(posting.getRegion().getName()).isEqualTo("서울");
        assertThat(posting.getExperience()).isNull();
        assertThat(posting.getJobCategory()).isEqualTo(JobCategory.EDUCATION);
        assertThat(runs("success")).isEqualTo(1);
    }

    @Test
    @DisplayName("두 번 돌려도 늘지 않는다")
    void secondRunAddsNothing() {
        items(item(1), item(2));

        crawl();
        crawl();

        assertThat(collected()).hasSize(2);
    }

    @ParameterizedTest
    @CsvSource(
            delimiter = '|',
            value = {"정규교원 ＞ 보통교과|EDUCATION", "기간제 근로자(봉사자 포함) ＞ 기타 ＞ 미화원|", "사립학교사무직원(정규직) ＞ 교육행정직|"})
    @DisplayName("직무는 모든 채용 직종이 교원일 때만 교육이다")
    void jobCategory(String given, JobCategory expected) {
        Map<String, Object> item = item(1);
        item.put("jobCategories", List.of(category(given)));
        items(item);

        crawl();

        assertThat(at(1).getJobCategory()).isEqualTo(expected);
    }

    @Test
    @DisplayName("교원이 아닌 직종이 섞이면 직무를 비우고, 구 이름이 아닌 지역은 비운다")
    void mixedCategoryAndUnknownArea() {
        Map<String, Object> item = item(1);
        item.put("areaName", "지어낸지역");
        item.put("jobCategories", List.of(category("정규교원 ＞ 보통교과"), category("기간제 근로자(봉사자 포함) ＞ 기타")));
        items(item);

        crawl();

        assertThat(at(1).getJobCategory()).isNull();
        assertThat(at(1).getRegion()).isNull();
    }

    @Test
    @DisplayName("한 건이 배열이 아닌 객체로 와도 저장한다")
    void singleObjectItem() {
        Map<String, Object> body = Map.of("totalCount", 1, "items", Map.of("item", item(1)));
        Map<String, Object> response = Map.of("header", Map.of("resultCode", "00"), "body", body);
        site.put(url(1), 200, "application/json", null, json.writeValueAsString(Map.of("response", response)));

        crawl();

        assertThat(collected()).hasSize(1);
        assertThat(runs("success")).isEqualTo(1);
    }

    @Test
    @DisplayName("접수 마감 시각은 서울 날짜로 바꾼다")
    void deadlineInSeoul() {
        Map<String, Object> item = item(1);
        item.put("receiptEndAt", "2099-12-30T20:00:00Z");
        items(item);

        crawl();

        assertThat(at(1).getDeadline()).isEqualTo(LocalDate.of(2099, 12, 31));
    }

    /** 1, 2번을 모은 뒤 2번이 빠진 목록을 준다. 온전한 목록이면 2번이 마감된다. */
    private void collectOneAndTwo() {
        items(item(1), item(2));
        crawl();
    }

    private void assertStillOpen(int number) {
        assertThat(at(number).getStatus()).isEqualTo(PostingStatus.OPEN);
        assertThat(at(number).getSourceRemovedAt()).isNull();
    }

    @Test
    @DisplayName("온전히 읽은 목록에서 빠진 공고는 마감한다")
    void closesMissing() {
        collectOneAndTwo();
        items(item(1));

        crawl();

        assertStillOpen(1);
        assertThat(at(2).getStatus()).isEqualTo(PostingStatus.CLOSED);
    }

    @Test
    @DisplayName("총 개수보다 적게 받으면 받은 것은 저장하고 마감하지 않는다")
    void keepsOpenWhenShort() {
        collectOneAndTwo();
        page(1, 3, List.of(item(1), item(3)));
        page(2, 3, List.of());

        crawl();

        assertStillOpen(2);
        assertStillOpen(3);
    }

    @Test
    @DisplayName("쪽마다 총 개수가 다르면 마감하지 않는다")
    void keepsOpenWhenTotalChanges() {
        collectOneAndTwo();
        page(1, 101, range(101, 200));
        page(2, 100, List.of(item(1)));

        crawl();

        assertStillOpen(2);
    }

    @Test
    @DisplayName("총 개수가 정수가 아니면 회차를 멈춘다")
    void stopsWithoutTotal() {
        collectOneAndTwo();
        site.put(
                url(1),
                200,
                "application/json",
                null,
                "{\"response\":{\"header\":{\"resultCode\":\"00\"},\"body\":{}}}");

        crawl();

        assertStillOpen(2);
        assertThat(runs("failed")).isEqualTo(1);
    }

    @Test
    @DisplayName("같은 공고가 두 번 오면 한 번만 저장하고 마감하지 않는다")
    void sameDuplicate() {
        collectOneAndTwo();
        items(item(3), item(3));

        crawl();

        assertThat(collected()).hasSize(3);
        assertStillOpen(2);
    }

    @ParameterizedTest
    @CsvSource({"false", "true"})
    @DisplayName("같은 번호에 다른 값이 오면 순서와 상관없이 그 번호는 저장하지 않고 마감하지 않는다")
    void conflictingDuplicate(boolean reversed) {
        collectOneAndTwo();
        Map<String, Object> other = item(1);
        other.put("title", "지어낸 다른 채용");
        List<Map<String, Object>> given = new ArrayList<>(List.of(item(1), other));
        if (reversed) {
            Collections.reverse(given);
        }
        page(1, 2, given);

        crawl();

        assertThat(at(1).getTitle()).isEqualTo("지어낸 채용 1");
        assertStillOpen(2);
    }

    @ParameterizedTest
    @CsvSource(
            delimiter = '|',
            value = {
                "receiptEndAt|2099-02-30T10:00:00+09:00",
                "receiptEndAt|상시",
                "receiptEndAt|''",
                "statusName|지어낸상태",
                "statusName|''",
                "rcrtSn|번호없음",
                "detailPath|https://elsewhere.example/1",
                "title|''",
                "institutionName|''"
            })
    @DisplayName("날짜, 상태, 번호, 링크, 제목, 기관명을 읽지 못하면 그 공고는 저장하지 않고 마감하지 않는다")
    void unreadableItem(String field, String value) {
        collectOneAndTwo();
        Map<String, Object> broken = item(3);
        broken.put(field, value);
        items(item(1), broken);

        crawl();

        assertThat(collected()).hasSize(2);
        assertStillOpen(2);
    }

    @ParameterizedTest
    @CsvSource({"22,blocked", "30,failed"})
    @DisplayName("게이트웨이 오류가 오면 그 회차를 멈추고, 응답 글과 키는 로그에 없다")
    void stopsOnGatewayError(String code, String outcome, CapturedOutput output) {
        collectOneAndTwo();
        site.put(
                url(1),
                200,
                "text/xml",
                null,
                "<OpenAPI_ServiceResponse><cmmMsgHeader><errMsg>" + SECRET + "</errMsg><returnReasonCode>" + code
                        + "</returnReasonCode></cmmMsgHeader></OpenAPI_ServiceResponse>");

        crawl();

        assertStillOpen(2);
        assertThat(runs(outcome)).isEqualTo(1);
        assertThat(output).contains("status=" + code).doesNotContain("표시글").doesNotContain("made-up");
    }

    @Test
    @DisplayName("성공 코드가 아니면 회차를 멈춘다")
    void stopsOnResultCode() {
        collectOneAndTwo();
        site.put(
                url(1),
                200,
                "application/json",
                null,
                "{\"response\":{\"header\":{\"resultCode\":\"03\"},\"body\":{\"totalCount\":0}}}");

        crawl();

        assertStillOpen(2);
        assertThat(runs("failed")).isEqualTo(1);
    }

    @Test
    @DisplayName("담당자 이름, 전화번호, 메일과 본문은 DB 와 로그에 남기지 않는다. 키도 로그에 없다")
    void keepsNoContact(CapturedOutput output) {
        Map<String, Object> item = item(1);
        item.put("title", "지어낸 강사 채용 (담당자: 홍길동 02-000-0000, made@school.example)");
        for (String field : List.of(
                "descriptionHtml", "jobName", "requiredDocuments", "baseAddress", "detailAddress", "salaryAmount")) {
            item.put(field, SECRET);
        }
        item.put("attachments", List.of(Map.of("originalFileName", SECRET)));
        Map<String, Object> broken = item(2);
        broken.put("receiptEndAt", SECRET);
        items(item, broken);

        crawl();

        List<?> rows = entityManager
                .createNativeQuery("select concat_ws('|', p.title, p.experience, p.description, p.source_url, c.name)"
                        + " from job_postings p join companies c on c.id = p.company_id"
                        + " where c.name = '지어낸초등학교'")
                .getResultList();
        assertThat(rows).hasSize(1);
        assertThat(rows.toString())
                .contains("지어낸 강사 채용")
                .doesNotContain("홍길동", "02-000-0000", "made@school.example", "표시글", "made-up");
        assertThat(output).doesNotContain("홍길동", "02-000-0000", "made@school.example", "표시글", "made-up");
    }

    @Test
    @DisplayName("기관명에 연락처가 섞이면 그 공고와 회사를 만들지 않고 마감하지 않는다")
    void contactInInstitutionName() {
        collectOneAndTwo();
        Map<String, Object> broken = item(3);
        broken.put("institutionName", "지어낸가상학교 (담당자 홍길동 02-000-0000)");
        items(item(1), broken);

        crawl();

        assertThat(collected()).hasSize(2);
        assertStillOpen(2);
        List<?> companies = entityManager
                .createNativeQuery("select name from companies where name like '지어낸가상학교%'")
                .getResultList();
        assertThat(companies).isEmpty();
    }
}
