package com.back.domain.posting.crawl;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.back.domain.posting.entity.JobPosting;
import com.back.domain.posting.entity.PostingRequirement;
import com.back.domain.posting.entity.PostingStatus;
import com.back.domain.posting.entity.RequirementKind;
import com.back.domain.posting.repository.JobPostingRepository;
import com.back.domain.reference.entity.Education;
import com.back.domain.reference.entity.JobCategory;
import com.back.support.TestcontainersConfiguration;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import jakarta.persistence.EntityManager;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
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

/** 지어낸 응답으로 공공기관 채용정보 수집기를 끝까지 돌려 DB, 숫자, 로그를 본다. 실제 API 는 부르지 않는다. */
@SpringBootTest
@ActiveProfiles("test")
@Import(TestcontainersConfiguration.class)
@ExtendWith(OutputCaptureExtension.class)
@Transactional
class PublicJobsCollectorTest {

    private static final String SERVICE_KEY = "made-up+key/=";
    private static final String PREFIX = "https://job.alio.go.kr/recruitview.do?idx=";
    /** 자격, 우대 글과 담당자 정보 자리에 넣는 지어낸 글. 어디에도 남으면 안 된다. */
    private static final String SECRET = "자격표시글 담당자 010-0000-0000";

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
        return "https://apis.data.go.kr/1051000/recruitment/list?serviceKey=made-up%2Bkey%2F%3D"
                + "&resultType=json&ongoingYn=Y&numOfRows=50&pageNo=" + page;
    }

    private static Map<String, Object> item(int number) {
        Map<String, Object> item = new LinkedHashMap<>();
        item.put("recrutPblntSn", number);
        item.put("instNm", "지어낸공단");
        item.put("recrutPbancTtl", "직원 채용 " + number);
        item.put("pbancEndYmd", "20991231");
        item.put("workRgnNmLst", "서울");
        item.put("recrutSeNm", "신입");
        item.put("ncsCdNmLst", "경영.회계.사무");
        item.put("aplyQlfcCn", SECRET);
        item.put("prefCn", SECRET);
        item.put("prefCondCn", SECRET);
        item.put("disqlfcRsn", SECRET);
        item.put("scrnprcdrMthdExpln", SECRET);
        item.put("srcUrl", "https://institution.example");
        return item;
    }

    private void page(int page, int totalCount, List<Map<String, Object>> items) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("resultCode", 200);
        body.put("resultMsg", "성공");
        body.put("totalCount", totalCount);
        body.put("result", items);
        site.put(url(page), 200, "application/json", null, json.writeValueAsString(body));
    }

    private void items(Map<String, Object>... items) {
        page(1, items.length, List.of(items));
    }

    private CrawlRunner runner(String serviceKey) {
        CrawlProperties properties = new CrawlProperties(
                "",
                "team@jobs.example",
                Map.of("public-jobs", new CrawlProperties.Collector(true)),
                List.of(),
                List.of());
        return new CrawlRunner(
                List.of(new PublicJobsCollector(serviceKey, json)),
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
        return registry.counter("crawl.runs", "collector", "public-jobs", "outcome", outcome)
                .count();
    }

    @Test
    @DisplayName("키가 없으면 켜 두어도 아무것도 요청하지 않는다")
    void doesNotRunWithoutKey(CapturedOutput output) {
        runner(" ").run("all");

        assertThat(site.requested).isEmpty();
        assertThat(runs("success") + runs("failed") + runs("blocked")).isZero();
        assertThat(output).contains("public-jobs").contains("돌지 않");
    }

    @Test
    @DisplayName("여러 쪽을 끝까지 읽어 사실 값을 저장한다. robots.txt 는 읽지 않는다")
    void readsEveryPage() {
        page(
                1,
                51,
                IntStream.rangeClosed(1, 50)
                        .mapToObj(PublicJobsCollectorTest::item)
                        .toList());
        page(2, 51, List.of(item(51)));

        crawl();

        assertThat(collected()).hasSize(51);
        assertThat(site.requested).containsExactly(url(1), url(2));
        JobPosting posting = at(51);
        assertThat(posting.getCompany().getName()).isEqualTo("지어낸공단");
        assertThat(posting.getTitle()).isEqualTo("직원 채용 51");
        assertThat(posting.getDeadline()).isEqualTo(LocalDate.of(2099, 12, 31));
        assertThat(posting.getRegion().getName()).isEqualTo("서울");
        assertThat(posting.getExperience()).isEqualTo("신입");
        assertThat(posting.getMinCareerYears()).isZero();
        assertThat(posting.getJobCategory()).isNull();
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
            value = {"서울|서울", "광주|전남광주", "전남|전남광주", "광주,전남|전남광주", "서울,경기|", "''|"})
    @DisplayName("근무지역이 우리 표의 한 곳일 때만 채운다")
    void region(String given, String expected) {
        Map<String, Object> item = item(1);
        item.put("workRgnNmLst", given);
        items(item);

        crawl();

        assertThat(at(1).getRegion() == null ? null : at(1).getRegion().getName())
                .isEqualTo(expected);
    }

    @ParameterizedTest
    @CsvSource(
            delimiter = '|',
            value = {
                "보건.의료|HEALTHCARE",
                "건설|CONSTRUCTION",
                "금융.보험|FINANCE",
                "영업판매|SALES",
                "운전.운송|LOGISTICS",
                "사회복지.종교|PUBLIC_WELFARE",
                "이용.숙박.여행.오락.스포츠,음식서비스|PERSONAL_SERVICE",
                "보건.의료,경영.회계.사무|",
                "보건.의료,건설|",
                "정보통신|",
                "''|"
            })
    @DisplayName("직무는 분류가 모두 같은 직무를 가리킬 때만 채운다")
    void jobCategory(String given, JobCategory expected) {
        Map<String, Object> item = item(1);
        item.put("ncsCdNmLst", given);
        items(item);

        crawl();

        assertThat(at(1).getJobCategory()).isEqualTo(expected);
    }

    @Test
    @DisplayName("마감일이 비면 상시 채용으로 저장한다")
    void noDeadline() {
        Map<String, Object> item = item(1);
        item.put("pbancEndYmd", "");
        items(item);

        crawl();

        assertThat(at(1).getDeadline()).isNull();
    }

    @Test
    @DisplayName("자격, 우대 글과 담당자 정보는 DB 와 로그에 남기지 않는다. 키도 로그에 없다")
    void keepsNoText(CapturedOutput output) {
        Map<String, Object> broken = item(2);
        broken.put("pbancEndYmd", SECRET);
        items(item(1), broken);

        crawl();

        assertThat(collected()).hasSize(1);
        List<?> rows = entityManager
                .createNativeQuery("select concat_ws('|', p.title, p.experience, p.description, p.source_url, c.name)"
                        + " from job_postings p join companies c on c.id = p.company_id where c.name = '지어낸공단'")
                .getResultList();
        assertThat(rows).hasSize(1);
        assertThat(rows.toString())
                .doesNotContain("자격표시글")
                .doesNotContain("010-0000-0000")
                .doesNotContain("made-up");
        assertThat(output)
                .doesNotContain("자격표시글")
                .doesNotContain("010-0000-0000")
                .doesNotContain("made-up");
    }

    @ParameterizedTest
    @CsvSource({"22,blocked", "30,failed"})
    @DisplayName("오류 코드가 오면 그 회차를 멈추고 아무 공고도 닫지 않는다")
    void stopsOnErrorCode(String code, String outcome, CapturedOutput output) {
        items(item(1), item(2));
        crawl();
        site.put(
                url(1),
                200,
                "text/xml",
                null,
                "<OpenAPI_ServiceResponse><cmmMsgHeader><errMsg>" + SECRET + "</errMsg><returnReasonCode>" + code
                        + "</returnReasonCode></cmmMsgHeader></OpenAPI_ServiceResponse>");

        crawl();

        assertThat(at(2).getStatus()).isEqualTo(PostingStatus.OPEN);
        assertThat(runs(outcome)).isEqualTo(1);
        assertThat(output).contains("status=" + code).doesNotContain("자격표시글").doesNotContain("made-up");
    }

    @ParameterizedTest
    @CsvSource(
            delimiter = '|',
            value = {
                "{\"resultCode\":3,\"totalCount\":0,\"result\":[]}",
                "{\"resultCode\":200,\"result\":[]}",
                "점검 중입니다"
            })
    @DisplayName("성공이 아니거나 총 개수를 모르는 응답이면 아무 공고도 닫지 않는다")
    void stopsOnUnknownAnswer(String answer) {
        items(item(1), item(2));
        crawl();
        site.put(url(1), 200, "application/json", null, answer);

        crawl();

        assertThat(at(2).getStatus()).isEqualTo(PostingStatus.OPEN);
        assertThat(runs("failed")).isEqualTo(1);
    }

    @Test
    @DisplayName("총 개수보다 적게 받으면 받은 것은 저장하고 아무 공고도 닫지 않는다")
    void keepsOpenWhenShort() {
        items(item(1), item(2));
        crawl();
        page(1, 3, List.of(item(1), item(3)));
        page(2, 3, new ArrayList<>());

        crawl();

        assertThat(at(3).getStatus()).isEqualTo(PostingStatus.OPEN);
        assertThat(at(2).getStatus()).isEqualTo(PostingStatus.OPEN);
    }

    private void assertStillOpen(int number) {
        assertThat(at(number).getStatus()).isEqualTo(PostingStatus.OPEN);
        assertThat(at(number).getSourceRemovedAt()).isNull();
    }

    private List<Map<String, Object>> range(int from, int to) {
        return IntStream.rangeClosed(from, to)
                .mapToObj(PublicJobsCollectorTest::item)
                .toList();
    }

    @Test
    @DisplayName("읽는 사이에 목록이 줄어 공고가 앞 쪽으로 밀려도 마감하지 않는다")
    void keepsOpenWhenListShiftsWhilePaging() {
        page(1, 51, range(1, 50));
        page(2, 51, range(51, 51));
        crawl();
        // 첫 쪽을 읽은 뒤 1번이 빠져 51번이 첫 쪽으로 옮겨 갔다.
        page(2, 50, List.of());

        crawl();

        assertStillOpen(51);
    }

    @Test
    @DisplayName("쪽마다 총 개수가 다르면 개수가 맞아 보여도 마감하지 않는다")
    void keepsOpenWhenTotalChanges() {
        page(1, 51, range(1, 50));
        page(2, 51, range(51, 51));
        crawl();
        page(1, 51, range(1, 49));
        page(2, 50, range(52, 52));

        crawl();

        assertStillOpen(50);
        assertStillOpen(51);
    }

    @Test
    @DisplayName("총 개수보다 많이 받아도 마감하지 않는다")
    void keepsOpenWhenMoreThanTotal() {
        items(item(1), item(2), item(3));
        crawl();
        page(1, 1, List.of(item(1), item(2)));

        crawl();

        assertStillOpen(3);
    }

    @ParameterizedTest
    @CsvSource({"-1", "1.5", "3000000000"})
    @DisplayName("총 개수가 0 이상의 정수가 아니면 회차를 멈추고 아무 공고도 닫지 않는다")
    void stopsOnBrokenTotal(String total) {
        items(item(1), item(2));
        crawl();
        site.put(
                url(1),
                200,
                "application/json",
                null,
                "{\"resultCode\":200,\"totalCount\":" + total + ",\"result\":[]}");

        crawl();

        assertStillOpen(2);
        assertThat(runs("failed")).isEqualTo(1);
    }

    @Test
    @DisplayName("진행 중 목록에서 빠진 공고는 마감한다")
    void closesMissing() {
        items(item(1), item(2));
        crawl();
        items(item(1));

        crawl();

        assertThat(at(2).getStatus()).isEqualTo(PostingStatus.CLOSED);
    }

    private static final String DETAIL = "https://apis.data.go.kr/1051000/recruitment/detail?serviceKey="
            + "made-up%2Bkey%2F%3D&resultType=json&sn=";

    private void detail(int number, Object result) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("resultCode", 200);
        body.put("result", result);
        site.put(DETAIL + number, 200, "application/json", null, json.writeValueAsString(body));
    }

    private Optional<String> readBody(int number) {
        PublicJobsCollector collector = new PublicJobsCollector(SERVICE_KEY, json);
        CrawlSession session = new CrawlSession(
                site,
                new RequestThrottle(() -> 0L, duration -> {}),
                collector.hosts(),
                collector.apiHosts(),
                "team@x.test");
        return collector.readBody(session, PREFIX + number);
    }

    private static Map<String, Object> texts(int number, String required, String preferred, String condition) {
        Map<String, Object> item = item(number);
        item.put("aplyQlfcCn", required);
        item.put("prefCn", preferred);
        item.put("prefCondCn", condition);
        return item;
    }

    @Test
    @DisplayName("원문 대신 일련번호로 상세를 불러 지원 자격, 우대 내용, 우대 조건만 읽는다")
    void readsQualificationTexts() {
        Map<String, Object> posting = texts(7, "면허 소지자", "경력자 우대", "거주자 우대");
        detail(7, posting);
        // 목록처럼 배열로 와도 읽는다.
        detail(8, List.of(texts(8, "자격증 소지자", "", "")));

        assertThat(readBody(7)).hasValue("지원 자격:\n면허 소지자\n우대 내용:\n경력자 우대\n우대 조건:\n거주자 우대");
        assertThat(readBody(8)).hasValue("지원 자격:\n자격증 소지자");
        assertThat(site.requested).containsExactly(DETAIL + 7, DETAIL + 8);
    }

    @Test
    @DisplayName("자격 글이 비어 있으면 빈 글을 돌려주고, 칸이 없거나 다른 공고의 답이면 읽기 실패다")
    void emptyOrUnexpectedDetail() {
        detail(1, texts(1, " ", "우대 글", ""));
        Map<String, Object> withoutField = item(2);
        withoutField.remove("aplyQlfcCn");
        detail(2, withoutField);
        detail(3, texts(4, "남의 자격", "", ""));
        detail(5, List.of());

        assertThat(readBody(1)).hasValue("");
        for (int number : new int[] {2, 3, 5}) {
            assertThatThrownBy(() -> readBody(number))
                    .isInstanceOf(IllegalStateException.class)
                    .hasMessageNotContaining("자격");
        }
    }

    private List<String> requirementsOf(int number) {
        return entityManager
                .createQuery(
                        "select r from PostingRequirement r where r.posting.id = :id order by r.sortOrder, r.id",
                        PostingRequirement.class)
                .setParameter("id", at(number).getId())
                .getResultList()
                .stream()
                .map(row -> row.getKind() + "|" + row.getContent() + "|" + row.getMinEducation())
                .toList();
    }

    private void crawlWithEducation(String education) {
        Map<String, Object> item = item(1);
        item.put("acbgCondNmLst", education);
        items(item);
        crawl();
    }

    @Test
    @DisplayName("학력 조건은 AI 없이 가장 낮은 학력의 필수 요건 한 줄로 들어가고, 바뀌면 고친다")
    void fillsEducation() {
        crawlWithEducation("");
        assertThat(requirementsOf(1)).isEmpty();

        // 이미 모은 공고에도 채운다.
        crawlWithEducation("대졸(4년),대졸(2~3년),석사");
        assertThat(requirementsOf(1)).containsExactly("REQUIRED|학력: 전문대졸 이상|ASSOCIATE");

        crawlWithEducation("고졸");
        crawlWithEducation("고졸");
        assertThat(requirementsOf(1)).containsExactly("REQUIRED|학력: 고졸 이상|HIGH");

        crawlWithEducation("학력무관,고졸");
        assertThat(requirementsOf(1)).isEmpty();
    }

    @Test
    @DisplayName("AI 정리가 먼저 된 공고에 학력을 채우면 AI 가 낸 학력 기준은 비워 두 번 세지 않는다")
    void educationAfterOrganizing() {
        crawlWithEducation("");
        entityManager.persist(new PostingRequirement(
                at(1), RequirementKind.REQUIRED, "대학 졸업", null, null, null, Education.BACHELOR, 0));

        crawlWithEducation("고졸");

        assertThat(requirementsOf(1)).containsExactly("REQUIRED|학력: 고졸 이상|HIGH", "REQUIRED|대학 졸업|null");
    }

    @ParameterizedTest
    @CsvSource({"대졸(4년), BACHELOR", "석사, MASTER", "박사, DOCTOR", "학력무관, null", "'중졸이하,고졸', null", "처음 보는 값, null"})
    @DisplayName("알 수 없는 학력 값이 섞이면 가장 낮은 것을 알 수 없어 비운다")
    void educationLabels(String label, String expected) {
        crawlWithEducation(label);

        assertThat(requirementsOf(1).stream().map(row -> row.substring(row.lastIndexOf('|') + 1)))
                .containsExactlyElementsOf("null".equals(expected) ? List.of() : List.of(expected));
    }

    @Test
    @DisplayName("연락처를 지우면 남는 자격이 없는 공고는 빈 글로 본다")
    void qualificationWithOnlyContacts() {
        detail(1, texts(1, "문의: 홍길동 ☎ 02-123-4567", "경력자 우대", ""));

        assertThat(readBody(1)).hasValue("");
    }
}
