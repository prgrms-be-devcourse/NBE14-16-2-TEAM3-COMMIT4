package com.back.domain.posting.crawl;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.back.domain.posting.entity.JobPosting;
import com.back.domain.posting.entity.PostingStatus;
import com.back.domain.posting.repository.JobPostingRepository;
import com.back.support.TestcontainersConfiguration;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import jakarta.persistence.EntityManager;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.annotation.Transactional;

/** 지어낸 화면으로 자체 채용 화면 수집기를 끝까지 돌려 DB 를 본다. 실제 사이트는 부르지 않는다. */
@SpringBootTest(
        properties = {
            "app.crawl.html.madeup.company=지어낸화면회사",
            "app.crawl.html.madeup.list-url=https://jobs.example/list",
            "app.crawl.html.madeup.row=a.row",
            "app.crawl.html.madeup.title=.title",
            "app.crawl.html.madeup.link-pattern=no=([0-9]+)",
            "app.crawl.html.madeup.link-template=https://jobs.example/view?no={1}",
            "app.crawl.html.madeup.experience=.career",
            "app.crawl.html.madeup.date=.date",
            "app.crawl.html.madeup.place=.place",
            "app.crawl.html.madeup.korean-places=본원",
            "app.crawl.html.madeup.total=.count",
            "app.crawl.html.madeup.body=.content"
        })
@ActiveProfiles("test")
@Import(TestcontainersConfiguration.class)
@Transactional
class HtmlCollectorTest {

    private static final String LIST = "https://jobs.example/list";
    private static final String LINK = "https://jobs.example/view?no=";

    @Autowired
    private List<PostingCollector> collectors;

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

    private static String row(int number, String title, String date, String place) {
        return """
                <a class="row" href="/detail?no=%d&page=1">
                  <p class="title"> %s </p>
                  <span class="date">%s</span>
                  <div class="career">신입</div>
                  <div class="place">%s</div>
                  <p class="memo">지어낸 안내 글</p>
                </a>
                """.formatted(number, title, date, place);
    }

    private static String row(int number) {
        return row(number, "지어낸 직무 " + number, "상시채용", "본원");
    }

    private void list(int total, String... rows) {
        site.html(LIST, "<b class=\"count\">" + total + "</b>" + String.join("", rows));
    }

    private void rows(String... rows) {
        list(rows.length, rows);
    }

    private void crawl() {
        CrawlProperties properties = new CrawlProperties(
                "",
                "team@jobs.example",
                Map.of("html-madeup", new CrawlProperties.Collector(true)),
                List.of(),
                List.of());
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

    private PostingCollector collector() {
        return collectors.stream()
                .filter(collector -> collector.key().equals("html-madeup"))
                .findFirst()
                .orElseThrow();
    }

    /** 저장된 공고 번호와 상태. */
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
    @DisplayName("설정에 적은 화면의 공고를 회사, 제목, 경력, 마감일, 원문 링크로 저장하고 본문은 비운다")
    void savesRows() {
        rows(row(1, "지어낸 직무 1", "2099-01-02 ~ 2099-03-04", "본원"), row(2));

        crawl();

        JobPosting first = at(1);
        assertThat(first.getCompany().getName()).isEqualTo("지어낸화면회사");
        assertThat(first.getTitle()).isEqualTo("지어낸 직무 1");
        assertThat(first.getExperience()).isEqualTo("신입");
        assertThat(first.getDeadline()).isEqualTo(LocalDate.of(2099, 3, 4));
        assertThat(first.getDescription()).isNull();
        assertThat(at(2).getDeadline()).isNull();
        assertThat(site.requested).containsExactly("https://jobs.example/robots.txt", LIST);
    }

    @ParameterizedTest
    @ValueSource(strings = {"2020-01-02 ~ 채용시까지", "2020-01-02 ~"})
    @DisplayName("끝이 정해지지 않은 접수 기간의 시작일은 마감일이 아니다")
    void leavesOpenEndedPeriodWithoutDeadline(String period) {
        rows(row(1, "지어낸 직무", period, "본원"));

        crawl();

        assertThat(at(1).getDeadline()).isNull();
        assertThat(at(1).getStatus()).isEqualTo(PostingStatus.OPEN);
    }

    @Test
    @DisplayName("두 번 돌려도 늘지 않고, 목록에서 사라진 공고는 마감한다")
    void doesNotDuplicateAndClosesMissing() {
        rows(row(1), row(2));
        crawl();
        crawl();
        assertThat(collected()).hasSize(2);

        rows(row(1));
        crawl();

        assertThat(collected())
                .containsExactlyInAnyOrderEntriesOf(Map.of("1", PostingStatus.OPEN, "2", PostingStatus.CLOSED));
    }

    @Test
    @DisplayName("인재풀 글과 해외 근무지 공고는 담지 않는다")
    void skipsTalentPoolAndOverseas() {
        rows(
                row(1),
                row(2, "지어낸 인재 Pool", "상시채용", "본원"),
                row(3, "지어낸 직무", "인재풀", "본원"),
                row(4, "지어낸 직무", "상시채용", "Tokyo"),
                row(5, "지어낸 직무", "상시채용", "서울"));

        crawl();

        assertThat(collected()).containsOnlyKeys("1", "5");
    }

    @Test
    @DisplayName("줄을 하나도 못 고르면 마감하지 않는다")
    void keepsPostingsWhenNoRowMatches() {
        rows(row(1), row(2));
        crawl();

        site.html(LIST, "<b class=\"count\">0</b><ul class=\"new-design\"></ul>");
        crawl();

        assertThat(collected().values()).containsOnly(PostingStatus.OPEN).hasSize(2);
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "<a class=\"row\" href=\"/detail?no=2\"><p class=\"subject\">바뀐 제목 칸</p></a>",
                "<a class=\"row\" href=\"javascript:open(2)\"><p class=\"title\">바뀐 링크</p></a>",
                "<a class=\"row\"><p class=\"title\">링크 없음</p></a>"
            })
    @DisplayName("제목이나 링크를 못 뽑는 줄이 있으면 마감하지 않는다")
    void keepsPostingsWhenRowShapeChanged(String broken) {
        rows(row(1), row(2), row(3));
        crawl();

        rows(row(1), broken);
        crawl();

        assertThat(collected().values()).containsOnly(PostingStatus.OPEN).hasSize(3);
    }

    @Test
    @DisplayName("줄 수가 화면의 전체 건수보다 적으면 다 읽지 못한 것이라 마감하지 않는다")
    void keepsPostingsWhenTotalDiffers() {
        rows(row(1), row(2));
        crawl();

        list(2, row(1));
        crawl();

        assertThat(collected().values()).containsOnly(PostingStatus.OPEN).hasSize(2);
    }

    @Test
    @DisplayName("원문은 설정한 칸의 글만 읽는다")
    void readsOnlyBodyElement() {
        site.html(LINK + 1, "<header>지어낸 머리말</header><div class=\"content\"><p>지어낸 자격</p></div>");
        site.html(LINK + 2, "<div class=\"changed\">지어낸 자격</div>");
        CrawlSession session = new CrawlSession(
                site, new RequestThrottle(() -> 0L, duration -> {}), collector().hosts(), "team");

        assertThat(collector().readsBody()).isTrue();
        assertThat(collector().readBody(session, LINK + 1)).contains("지어낸 자격");
        assertThat(collector().readBody(session, LINK + 2)).isEmpty();
        assertThat(collector().readBody(session, "https://jobs.example/other")).isEmpty();
    }

    @Test
    @DisplayName("두 줄이 같은 링크면 마감하지 않고, 제목이 다르면 어느 쪽으로도 덮어쓰지 않는다")
    void keepsPostingsWhenLinksRepeat() {
        rows(row(1), row(2));
        crawl();

        rows(row(1), row(1, "지어낸 다른 직무", "상시채용", "본원"));
        crawl();

        assertThat(collected().values()).containsOnly(PostingStatus.OPEN).hasSize(2);
        assertThat(at(1).getTitle()).isEqualTo("지어낸 직무 1");
    }

    @ParameterizedTest
    @ValueSource(strings = {"지어낸 인재풀 등록", "지어낸 직무 2"})
    @DisplayName("거르는 줄이 다른 줄의 링크를 가져도 마감하지 않는다")
    void findsRepeatedLinkBeforeFiltering(String title) {
        rows(row(1), row(2));
        crawl();

        rows(row(1), row(1, title, "상시채용", title.endsWith("2") ? "Tokyo" : "본원"));
        crawl();

        assertThat(collected().values()).containsOnly(PostingStatus.OPEN).hasSize(2);
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', textBlock = """
                    2098.12.01 ～ 채용시까지     |
                    2098.12.01 〜 상시          |
                    2098.12.01 – 채용 시        |
                    2098.12.01 ~ 12.31          | 2098-12-31
                    2098.12.01 ～ 12월 31일     | 2098-12-31
                    2098.12.01 ~ 01/15          | 2099-01-15
                    2098.12.01 ~ 2099.01.15     | 2099-01-15
                    ~ 2098-12-31 18:00          | 2098-12-31
                    2098.12.01 - 채용시까지       |
                    2098.12.01부터 상시         |
                    ~ 2098.12.31 (채용 시 조기 마감) | 2098-12-31
                    2098.12.01 - 2098.12.31     | 2098-12-31
                    """)
    @DisplayName("접수 기간의 끝을 확정할 수 있을 때만 마감일로 저장한다")
    void readsEndOfPeriod(String period, LocalDate deadline) {
        rows(row(1, "지어낸 직무", period, "본원"));

        crawl();

        assertThat(at(1).getDeadline()).isEqualTo(deadline);
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "12.31",
                "~ 12.31",
                "D-3",
                "추후 공지",
                "오늘 마감",
                "마감임박",
                "",
                "2098.12.01부터",
                "2098.12.01 - 12.31",
                "2098.12.01 ~ 12월 말",
                "2098.02.01 ~ 2.30"
            })
    @DisplayName("끝나는 날을 확정할 수 없으면 저장해 둔 마감일을 지우지 않는다")
    void keepsDeadlineWhenEndIsUnclear(String period) {
        rows(row(1, "지어낸 직무", "~ 2099-03-04", "본원"));
        crawl();

        rows(row(1, "지어낸 새 직무", period, "본원"));
        crawl();

        assertThat(at(1).getTitle()).isEqualTo("지어낸 새 직무");
        assertThat(at(1).getDeadline()).isEqualTo(LocalDate.of(2099, 3, 4));
    }

    @Test
    @DisplayName("접수 기간 칸이 사라지면 마감일을 지우지 않고, 상시채용이라고 적으면 지운다")
    void tellsMissingDateCellFromAlwaysOpen() {
        rows(row(1, "지어낸 직무", "~ 2099-03-04", "본원"));
        crawl();

        rows(row(1).replace("class=\"date\"", "class=\"changed\""));
        crawl();
        assertThat(at(1).getDeadline()).isEqualTo(LocalDate.of(2099, 3, 4));

        rows(row(1));
        crawl();
        assertThat(at(1).getDeadline()).isNull();
    }

    @ParameterizedTest
    @CsvSource({
        "http://jobs.example/view?no={1}",
        "https://other.example/view?no={1}",
        "https://jobs.example.other.example/view?no={1}",
        "https://jobs.example@other.example/view?no={1}",
        "https://jobs.example{1}/view",
        "https://{1}/view"
    })
    @DisplayName("원문 링크 틀은 https 이고 호스트가 목록과 같아야 한다")
    void rejectsLinkOutsideListHost(String template) {
        HtmlCollector.Site other = new HtmlCollector.Site(
                "지어낸회사", LIST, "a", "p", "no=([0-9]+)", template, null, null, null, null, null, null);

        assertThatThrownBy(() -> new HtmlCollector("other", other, null)).isInstanceOf(IllegalArgumentException.class);
    }

    @ParameterizedTest
    @ValueSource(strings = {"/detail?no=2A", "/detail?no=2-1", "/detail?xno=2"})
    @DisplayName("번호의 일부만 맞는 링크는 공고로 담지 않고 마감도 하지 않는다")
    void rejectsPartialNumber(String href) {
        rows(row(1), row(3));
        crawl();

        rows(row(1), row(2).replaceAll("href=\"[^\"]*\"", "href=\"" + href + "\""));
        crawl();

        assertThat(collected().values()).containsOnly(PostingStatus.OPEN).hasSize(2);
        assertThat(collected()).containsOnlyKeys("1", "3");
    }

    @Test
    @DisplayName("인재풀이라는 말 뒤에 직무가 이어지는 채용 공고는 저장하고 마감하지 않는다")
    void keepsRecruitingPostingAboutTalentPool() {
        rows(row(1, "지어낸 직무", "상시채용", "본원"), row(2));
        crawl();

        rows(row(1, "지어낸 인재풀 운영 담당", "상시채용", "본원"), row(2));
        crawl();

        assertThat(at(1).getStatus()).isEqualTo(PostingStatus.OPEN);
        assertThat(at(1).getTitle()).isEqualTo("지어낸 인재풀 운영 담당");
    }

    @Test
    @DisplayName("제목과 경력의 메일 주소와 전화번호는 저장하지 않는다")
    void removesContactsBeforeSaving() {
        rows(
                row(1, "지어낸 직무 (문의: jobs@example.com)", "상시채용", "본원").replace(">신입<", ">신입 010-1234-5678<"),
                row(2, "지어낸 직무 02-123-4567", "상시채용", "본원").replace(">신입<", ">help@example.com<"));

        crawl();

        assertThat(at(1).getTitle()).isEqualTo("지어낸 직무");
        assertThat(at(1).getExperience()).isEqualTo("신입");
        assertThat(at(2).getTitle()).isEqualTo("지어낸 직무");
        assertThat(at(2).getExperience()).isNull();
    }
}
