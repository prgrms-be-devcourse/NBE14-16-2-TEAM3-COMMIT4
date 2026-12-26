package com.back.domain.posting.crawl;

import static org.assertj.core.api.Assertions.assertThat;

import com.back.domain.posting.entity.JobPosting;
import com.back.domain.posting.entity.PostingStatus;
import com.back.domain.posting.repository.JobPostingRepository;
import com.back.domain.reference.repository.RegionRepository;
import com.back.support.TestcontainersConfiguration;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import jakarta.persistence.EntityManager;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;
import java.util.Map;
import java.util.stream.IntStream;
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
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

/** 지어낸 화면으로 나라일터 수집기를 끝까지 돌려 DB, 숫자, 로그를 본다. 실제 사이트는 열지 않는다. */
@SpringBootTest
@ActiveProfiles("test")
@Import(TestcontainersConfiguration.class)
@ExtendWith(OutputCaptureExtension.class)
@Transactional
class GojobsCollectorTest {

    private static final String SITE = "https://www.gojobs.go.kr";
    private static final String PREFIX = SITE + "/apmView.do?empmnsn=";
    // 한국 2030-03-10 04시. 협정 세계시로는 아직 3월 9일이다.
    private static final Clock TODAY = Clock.fixed(Instant.parse("2030-03-09T19:00:00Z"), ZoneId.of("Asia/Seoul"));
    private static final String LATER = "2030-04-01";
    // 본문, 첨부, 담당자 자리에 넣는 지어낸 글. 어디에도 남으면 안 된다.
    private static final String NAME = "가상담당자";
    private static final String PHONE = "010-0000-0000";
    private static final String MAIL = "nobody@made-up.example";
    private static final String SECRET = "본문비밀글 " + NAME + " " + PHONE + " " + MAIL;

    @Autowired
    private PostingSaver saver;

    @Autowired
    private PostingCloser closer;

    @Autowired
    private PostingChangeNotifier notifier;

    @Autowired
    private JobPostingRepository jobPostingRepository;

    @Autowired
    private RegionRepository regionRepository;

    @Autowired
    private EntityManager entityManager;

    @Autowired
    private PlatformTransactionManager transactionManager;

    private static final String EMPTY_ROW = "<tr><td class=\"emptyRow\" colspan=\"6\">자료가 없습니다.</td></tr>";

    private final FakeSite site = new FakeSite();
    private final SimpleMeterRegistry registry = new SimpleMeterRegistry();

    GojobsCollectorTest() {
        site.put(SITE + "/robots.txt", 200, "text/plain", null, "User-agent : Googlebot\nDisallow: /search.do\n");
    }

    private static String listUrl(int page) {
        return SITE + "/apmList.do?menuNo=401&selMenuNo=400&searchSdate=2030-03-10&pageIndex=" + page;
    }

    private static String row(int number, String title, String deadline) {
        return """
                <tr><td>1</td><td class="ta_l"><div><img alt="교육"/></div>
                <a href="javascript:fn_apmView('020', '%d')"> %s </a></td>
                <td> 지어낸교육청 </td><td> 2030-03-01</b> </td><td> %s </td><td> 3 </td></tr>
                """.formatted(number, title, deadline);
    }

    private static String row(int number) {
        return row(number, "직원 채용 " + number, LATER);
    }

    /** 검색 표와 목록 표, 쪽 번호. 실제 화면처럼 표 제목 안에 줄바꿈이 있고, 공고가 없는 쪽에는 안내 행 한 칸이 있다. */
    private void page(int page, int lastLink, String... rows) {
        tableBody(page, lastLink, rows.length == 0 ? EMPTY_ROW : String.join("", rows));
    }

    private void tableBody(int page, int lastLink, String body) {
        site.html(listUrl(page), """
                <table><caption>일반채용 모집공고
                    검색</caption><tr><th>기관명</th><td><input/></td></tr></table>
                <table id="apmTbl"><caption>일반채용 모집공고
                    리스트 - 번호, 공고명</caption>
                <thead><tr><th>번호</th><th>공고명</th><th>기관명</th><th>게시일</th><th>마감일</th><th>조회</th></tr></thead>
                <!-- DATA --><tbody>%s</tbody></table>
                <div id="paging"><a href="#" onclick="fn_egov_link_page(1); return false;">처음</a>
                <a href="#" onclick="fn_egov_link_page(%d); return false;">끝</a></div>
                """.formatted(body, lastLink));
    }

    /** 한 쪽짜리 목록과 그 다음의 빈 쪽. */
    private void list(String... rows) {
        page(1, 1, rows);
        page(2, 1);
    }

    private void detail(int number, String workArea) {
        site.html(PREFIX + number, """
                <table><tr><th>공고명</th><td>직원 채용</td></tr>
                <tr><th>근무지역</th><td> %s </td></tr>
                <tr><th>첨부파일</th><td><a href="/down">%s.hwp</a></td></tr></table>
                <div class="content">%s</div>
                """.formatted(workArea, NAME, SECRET));
    }

    private CrawlRunner runner(boolean enabled) {
        CrawlProperties properties = new CrawlProperties(
                "",
                "team@jobs.example",
                enabled ? Map.of("gojobs", new CrawlProperties.Collector(true)) : Map.of(),
                List.of(),
                List.of());
        return new CrawlRunner(
                List.of(new GojobsCollector(jobPostingRepository, regionRepository, TODAY)),
                properties,
                site,
                new RequestThrottle(() -> 0L, duration -> {}),
                saver,
                closer,
                notifier,
                new CrawlMetrics(registry));
    }

    private void crawl() {
        runner(true).run("all");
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

    private String regionOf(int number) {
        return at(number).getRegion() == null ? null : at(number).getRegion().getName();
    }

    @Test
    @DisplayName("켜지 않으면 아무것도 요청하지 않는다")
    void isOffByDefault() {
        list(row(1));

        runner(false).run("all");

        assertThat(site.requested).isEmpty();
    }

    @Test
    @DisplayName("기관명, 제목, 지역, 마감일, 원문 링크만 저장한다. 담당자 이름과 연락처, 본문은 DB 와 로그에 없다")
    void savesOnlyFacts(CapturedOutput output) {
        list(row(1), row(2, "상시 직원 채용", "상시채용"));
        detail(1, "인천광역시 부평구");
        detail(2, "서울특별시 종로구");

        crawl();

        JobPosting posting = at(1);
        assertThat(posting.getCompany().getName()).isEqualTo("지어낸교육청");
        assertThat(posting.getTitle()).isEqualTo("직원 채용 1");
        assertThat(posting.getDeadline()).isEqualTo(LocalDate.of(2030, 4, 1));
        assertThat(regionOf(1)).isEqualTo("인천");
        assertThat(at(2).getDeadline()).isNull();
        for (JobPosting saved : collected()) {
            assertThat(saved.getDescription()).isNull();
            assertThat(saved.getExperience()).isNull();
            assertThat(saved.getTitle() + saved.getCompany().getName() + saved.getSourceUrl())
                    .doesNotContain(NAME, PHONE, MAIL);
        }
        assertThat(output).doesNotContain(NAME, PHONE, MAIL, "본문비밀글");
    }

    @Test
    @DisplayName("상세 화면 모양이 다르면 그 공고는 저장하지 않고, 화면의 글을 로그에 남기지 않는다")
    void brokenDetailLeaksNothing(CapturedOutput output) {
        list(row(1));
        site.html(PREFIX + 1, "<div>" + SECRET + "</div>");

        crawl();

        assertThat(collected()).isEmpty();
        assertThat(output).contains("공고 하나 실패").doesNotContain(NAME, PHONE, MAIL, "본문비밀글");
    }

    @ParameterizedTest
    @CsvSource(
            delimiter = '|',
            value = {
                "부산광역시 해운대구|부산",
                "경기도 광주시|경기",
                "전라남도 여수시|전남광주",
                "서울특별시 종로구 세종대로 209|서울",
                "제주특별자치도 제주시|제주",
                // 쉼표로 나눈 곳이 모두 온전한 주소이고 시·도가 같으면 넣는다
                "서울특별시 중구, 서울특별시 종로구|서울",
                "서울 중구, 서울특별시 종로구|서울",
                // 분명하지 않으면 비운다
                "서울특별시 중구, 종로구|",
                "서울특별시 중구, 서울특별시 종로구 외|",
                "서울특별시 중구, 서울특별시 종로구 / 성북구|",
                "서울특별시 중구, 서울특별시 종로구,|",
                "서울특별시 중구 / 경기도 수원시|",
                "서울특별시 중구<br>경기도 수원시|",
                "서울특별시 중구<br/>수원시|",
                "서울특별시 중구 경기도 수원시|",
                "서울특별시 중구 외|",
                "서울특별시 중구, 경기도 수원시|",
                "전국|"
            })
    @DisplayName("지역은 근무지의 주소가 모두 분명하고 시·도가 하나일 때만 채운다")
    void region(String workArea, String expected) {
        list(row(1));
        detail(1, workArea);

        crawl();

        assertThat(regionOf(1)).isEqualTo(expected);
    }

    @Test
    @DisplayName("근무지역 칸이 없는 상세 화면의 공고는 지역만 비워 담고, 상세를 다시 열지 않으며, 사라진 공고는 마감한다")
    void savesPostingWithoutWorkArea() {
        list(row(1));
        detail(1, "서울특별시 중구");
        crawl();

        list(row(2));
        site.html(PREFIX + 2, """
                <table><tr><th>공고명</th><td>직원 채용 2</td></tr>
                <tr><th>기관명</th><td>지어낸교육청</td></tr>
                <tr><th>접수마감일</th><td>2030-04-01</td></tr></table>
                """);
        crawl();
        crawl();

        assertThat(regionOf(2)).isNull();
        assertThat(at(1).getStatus()).isEqualTo(PostingStatus.CLOSED);
        assertThat(site.requested).filteredOn((PREFIX + 2)::equals).hasSize(1);
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "<table><tr><th>공고명</th><td>직원 채용</td></tr></table>",
                "<table><tr><th>기관명</th><td>지어낸교육청</td></tr></table>",
                "<div>점검 중입니다</div>",
                "<table><tr><th>공고명</th><th>기관명</th><th>근무지역</th></tr></table>"
            })
    @DisplayName("공고명과 기관명 칸이 함께 있지 않거나 근무지역 값 칸이 없으면 화면이 바뀐 것이라 담지 않고 마감하지 않는다")
    void changedDetailSavesNothing(String body) {
        list(row(1));
        detail(1, "서울특별시 중구");
        crawl();

        list(row(2));
        site.html(PREFIX + 2, body);
        crawl();

        assertThat(collected()).hasSize(1);
        assertThat(at(1).getStatus()).isEqualTo(PostingStatus.OPEN);
    }

    @ParameterizedTest
    @CsvSource(
            delimiter = '|',
            value = {
                "환경미화 공무직 최종합격자 공고",
                "서류전형 합격자 및 면접시험 일정 공고",
                "기간제근로자 면접전형 결과 공고",
                "기간제근로자 면접 일정 안내",
                "임기제공무원 면접시험 계획 공고",
                "교육공무직원 대체직원 채용 취소 공고",
                "지어낸 경력경쟁채용 필기시험 일시 및 장소 공고",
                "임기제공무원 실기시험 일시·장소 안내",
                "공무직 면접 시간 및 장소 공고",
                "임기제공무원 경력경쟁임용시험 일부취소 공고"
            })
    @DisplayName("발표, 면접 일정, 취소 공고는 담지 않고 상세도 열지 않는다")
    void skipsResultNotices(String title) {
        list(row(1, title, LATER));
        detail(1, "서울특별시 중구");

        crawl();

        assertThat(collected()).isEmpty();
        assertThat(site.requested).doesNotContain(PREFIX + 1);
    }

    @ParameterizedTest
    @CsvSource(
            delimiter = '|',
            value = {
                "기간제교원 채용 재공고",
                "지방공무원 임용시험 시행계획 공고",
                "면접관 채용 공고",
                "결과관리 담당 직원 채용 계획 공고",
                "필기시험 감독관 모집 공고",
                "직원 채용 공고(필기시험 일시 및 장소 안내)",
                "직원 채용 공고 및 실기시험 일정 안내"
            })
    @DisplayName("재공고와 시행계획 공고처럼 모집하는 공고는 담는다")
    void keepsRecruitment(String title) {
        list(row(1, title, LATER));
        detail(1, "서울특별시 중구");

        crawl();

        assertThat(at(1).getTitle()).isEqualTo(title);
    }

    @Test
    @DisplayName("마지막 쪽 번호와 상관없이 빈 쪽이 나올 때까지 읽는다")
    void readsUntilEmptyPage() {
        page(1, 3, row(1));
        page(2, 3, row(2));
        page(3, 3);
        detail(1, "서울특별시 중구");
        detail(2, "서울특별시 중구");

        crawl();

        assertThat(collected()).hasSize(2);
        assertThat(site.requested).contains(listUrl(1), listUrl(2), listUrl(3)).doesNotContain(listUrl(4));
    }

    // 실제 실행처럼 트랜잭션 없이 읽는지 보려고 테스트 트랜잭션을 쓰지 않고, 넣은 것은 직접 지운다.
    @Test
    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    @DisplayName("두 번 돌려도 늘지 않고, 이미 있는 공고는 상세를 다시 읽지 않아도 지역이 남는다")
    void secondRunReadsOnlyNewDetails() {
        TransactionTemplate transaction = new TransactionTemplate(transactionManager);
        list(row(1));
        detail(1, "인천광역시 부평구");
        try {
            runner(true).run("all");
            runner(true).run("all");

            assertThat(site.requested).filteredOn((PREFIX + 1)::equals).hasSize(1);
            transaction.executeWithoutResult(status -> {
                assertThat(collected()).hasSize(1);
                assertThat(regionOf(1)).isEqualTo("인천");
            });
        } finally {
            transaction.executeWithoutResult(status -> jobPostingRepository.deleteAll(collected()));
        }
    }

    @Test
    @DisplayName("이미 있는 공고의 마감일과 제목은 목록을 읽을 때마다 고친다")
    void updatesDeadlineEveryRun() {
        list(row(1));
        detail(1, "인천광역시 부평구");
        crawl();

        list(row(1, "직원 채용 1 (연장)", "2030-05-01"));
        crawl();
        assertThat(at(1).getDeadline()).isEqualTo(LocalDate.of(2030, 5, 1));
        assertThat(at(1).getTitle()).isEqualTo("직원 채용 1 (연장)");

        list(row(1, "직원 채용 1 (연장)", "상시채용"));
        crawl();
        assertThat(at(1).getDeadline()).isNull();
        assertThat(regionOf(1)).isEqualTo("인천");
    }

    @Test
    @DisplayName("끝까지 읽었는데 안 보이거나 취소 공고로 바뀐 것은 마감한다")
    void closesMissing() {
        list(row(1), row(2), row(3));
        detail(1, "서울특별시 중구");
        detail(2, "서울특별시 중구");
        detail(3, "서울특별시 중구");
        crawl();

        list(row(1), row(3, "직원 채용 3 취소 공고", LATER));
        crawl();

        assertThat(at(1).getStatus()).isEqualTo(PostingStatus.OPEN);
        assertThat(at(2).getStatus()).isEqualTo(PostingStatus.CLOSED);
        assertThat(at(3).getStatus()).isEqualTo(PostingStatus.CLOSED);
    }

    /** 1, 2번 공고를 담아 둔다. 그 다음 회차에 2번이 안 보여도 마감하면 안 되는 화면을 준다. */
    private void collectTwo() {
        list(row(1), row(2));
        detail(1, "서울특별시 중구");
        detail(2, "서울특별시 중구");
        crawl();
        site.requested.clear();
    }

    private void assertNothingClosed(String reason) {
        for (int number : new int[] {1, 2}) {
            assertThat(at(number).getStatus()).isEqualTo(PostingStatus.OPEN);
            assertThat(at(number).getSourceRemovedAt()).isNull();
        }
        assertThat(registry.counter("crawl.removal.skipped", "collector", "gojobs", "reason", reason)
                        .count())
                .isEqualTo(1);
    }

    @Test
    @DisplayName("쪽 하나를 읽지 못하면 마감하지 않는다")
    void failedPageClosesNothing() {
        collectTwo();
        page(1, 2, row(1));
        site.status(listUrl(2), 500);

        crawl();

        assertNothingClosed("error");
    }

    @Test
    @DisplayName("검색 조건이 먹지 않아 지난 마감일이 보이면 마감하지도 담지도 않는다")
    void pastDeadlineClosesNothing() {
        collectTwo();
        list(row(1), row(3, "지난 채용", "2030-03-09"));

        crawl();

        assertNothingClosed("error");
        assertThat(collected()).hasSize(2);
    }

    @Test
    @DisplayName("목록이 갑자기 늘면 첫 쪽에서 멈추고 마감하지 않는다")
    void suddenGrowthClosesNothing() {
        collectTwo();
        page(1, 1615, row(1));

        crawl();

        assertNothingClosed("error");
        assertThat(site.requested).doesNotContain(listUrl(2));
    }

    @Test
    @DisplayName("안전 상한까지 읽어도 끝이 안 나오면 마감하지 않는다")
    void pageCapClosesNothing() {
        collectTwo();
        IntStream.rangeClosed(1, 300).forEach(page -> page(page, 300, row(1)));

        crawl();

        assertNothingClosed("error");
    }

    @Test
    @DisplayName("마지막 쪽 번호보다 한참 앞에서 빈 쪽이 오면 마감하지 않는다")
    void earlyEmptyPageClosesNothing() {
        collectTwo();
        page(1, 5, row(1));
        page(2, 5);

        crawl();

        assertNothingClosed("error");
    }

    @Test
    @DisplayName("중간 쪽에 목록 표가 없으면 끝으로 보지 않는다")
    void missingTableClosesNothing() {
        collectTwo();
        page(1, 1, row(1));
        site.html(listUrl(2), "<p>점검 중</p>");

        crawl();

        assertNothingClosed("error");
    }

    @Test
    @DisplayName("공고 링크를 읽지 못하는 행이 있으면 마감하지 않는다")
    void unreadableRowClosesNothing() {
        collectTwo();
        list(row(1), "<tr><td>2</td><td>바뀐 모양</td><td>지어낸교육청</td></tr>");

        crawl();

        assertNothingClosed("error");
    }

    @Test
    @DisplayName("같은 공고가 두 번 오면 읽는 사이에 목록이 밀린 것이라 마감하지 않는다")
    void duplicateNumberClosesNothing() {
        collectTwo();
        page(1, 2, row(1));
        page(2, 2, row(1));
        page(3, 2);

        crawl();

        assertNothingClosed("incomplete");
    }

    @Test
    @DisplayName("목록이 통째로 비면 마감하지 않는다")
    void emptyListClosesNothing() {
        collectTwo();
        page(1, 0);

        crawl();

        assertNothingClosed("empty_list");
    }

    @ParameterizedTest
    @CsvSource({"403", "429"})
    @DisplayName("막으면 멈춘다")
    void stopsWhenBlocked(int status) {
        collectTwo();
        site.status(listUrl(1), status);

        crawl();

        assertNothingClosed("error");
        assertThat(site.requested).containsExactly(SITE + "/robots.txt", listUrl(1));
        assertThat(registry.counter("crawl.runs", "collector", "gojobs", "outcome", "blocked")
                        .count())
                .isEqualTo(1);
    }

    @Test
    @DisplayName("robots.txt 가 막으면 목록을 요청하지 않는다")
    void respectsRobots() {
        site.put(SITE + "/robots.txt", 200, "text/plain", null, "User-agent: *\nDisallow: /\n");
        list(row(1));

        crawl();

        assertThat(site.requested).containsExactly(SITE + "/robots.txt");
    }

    @ParameterizedTest
    @CsvSource({"060", "INJAE"})
    @DisplayName("상세 주소가 다른 종류의 공고는 담지 않는다")
    void skipsOtherKinds(String kind) {
        list(row(1).replace("'020'", "'" + kind + "'"));
        detail(1, "서울특별시 중구");

        crawl();

        assertThat(collected()).isEmpty();
        assertThat(site.requested).doesNotContain(PREFIX + 1);
    }

    @Test
    @DisplayName("근무지역 이름표가 칸 안의 다른 태그에 싸여 있어도 읽는다")
    void readsWrappedRegionLabel() {
        list(row(1));
        site.html(PREFIX + 1, "<table><tr><th><label>근무지역</label></th><td>인천광역시 부평구</td></tr></table>");

        crawl();

        assertThat(regionOf(1)).isEqualTo("인천");
    }

    @Test
    @DisplayName("마지막 쪽 번호의 바로 앞 쪽이 비어도 마감하지 않는다")
    void emptyPageJustBeforeLastClosesNothing() {
        collectTwo();
        page(1, 3, row(1));
        page(2, 3);

        crawl();

        assertNothingClosed("error");
    }

    @Test
    @DisplayName("근무지 두 곳이 줄로 나뉘어 있으면 지역을 비운다")
    void leavesRegionEmptyForTwoLines() {
        list(row(1));
        detail(1, "서울특별시 중구\n수원시");

        crawl();

        assertThat(regionOf(1)).isNull();
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "",
                "<tr><td colspan=\"6\">일시 오류</td></tr>",
                "<tr><td class=\"emptyRow\" colspan=\"6\">일시 오류가 났습니다.</td></tr>",
                "<tr><td colspan=\"6\">자료가 없습니다.</td></tr>",
                "<tr><td class=\"emptyRow\">자료가 없습니다.</td></tr>",
                EMPTY_ROW + EMPTY_ROW
            })
    @DisplayName("실제 빈 쪽 안내가 아닌 쪽은 끝으로 보지 않는다")
    void brokenLastPageClosesNothing(String body) {
        collectTwo();
        page(1, 2, row(1));
        tableBody(2, 2, body);

        crawl();

        assertNothingClosed("error");
    }

    @Test
    @DisplayName("공고 행 사이에 깨진 행이 섞이면 마감하지 않는다")
    void brokenRowAmongPostingsClosesNothing() {
        collectTwo();
        list(row(1), "<tr><td colspan=\"6\">일시 오류</td></tr>");

        crawl();

        assertNothingClosed("error");
    }
}
