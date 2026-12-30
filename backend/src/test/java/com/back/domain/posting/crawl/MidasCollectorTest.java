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
import java.util.stream.IntStream;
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
import tools.jackson.databind.json.JsonMapper;

/** 지어낸 응답으로 마이다스 수집기를 끝까지 돌려 DB 를 본다. 실제 사이트는 부르지 않는다. */
@SpringBootTest(properties = {"app.crawl.midas.madeupone.company=지어낸일호", "app.crawl.midas.madeuptwo.company=지어낸이호"})
@ActiveProfiles("test")
@Import(TestcontainersConfiguration.class)
@Transactional
class MidasCollectorTest {

    private static final String API = "https://api-recruiter.recruiter.co.kr";
    private static final String LIST = API + "/position/v1/jobflex";
    private static final String ONE = "madeupone";
    private static final String TWO = "madeuptwo";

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
    private final JsonMapper json = JsonMapper.builder().build();

    MidasCollectorTest() {
        site.put(API + "/robots.txt", 200, "text/plain", null, "User-agent: *\nAllow: /position/\nDisallow: /\n");
    }

    private static Map<String, Object> position(int number) {
        Map<String, Object> position = new LinkedHashMap<>();
        position.put("positionSn", number);
        position.put("title", "지어낸 직무 " + number);
        position.put("submissionStatus", "IN_SUBMISSION");
        position.put("careerType", "CAREER");
        position.put("recruitmentType", "GENERAL");
        position.put("startDateTime", "2026-01-01T00:00:00");
        position.put("endDateTime", "2099-03-31T23:59:59");
        return position;
    }

    private static Map<String, Object> position(int number, String field, Object value) {
        Map<String, Object> position = position(number);
        position.put(field, value);
        return position;
    }

    private void page(String company, int page, int total, List<Map<String, Object>> positions) {
        site.post(
                LIST,
                company + ".recruiter.co.kr",
                page,
                200,
                json.writeValueAsString(Map.of("pagination", Map.of("totalCount", total), "list", positions)));
    }

    @SafeVarargs
    private void positions(String company, Map<String, Object>... positions) {
        page(company, 1, positions.length, Arrays.asList(positions));
    }

    private void crawl(String... enabled) {
        CrawlProperties properties = new CrawlProperties(
                "",
                "team@jobs.example",
                Arrays.stream(enabled)
                        .collect(
                                Collectors.toMap(name -> "midas-" + name, name -> new CrawlProperties.Collector(true))),
                List.of(),
                List.of());
        new CrawlRunner(
                        collectors.stream()
                                .filter(collector -> collector.key().startsWith("midas-madeup"))
                                .toList(),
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

    private static String link(String company, int number) {
        return "https://" + company + ".recruiter.co.kr/career/jobs/" + number;
    }

    private JobPosting at(String company, int number) {
        return jobPostingRepository
                .findByOwnerUserIdIsNullAndSourceUrl(link(company, number))
                .orElseThrow();
    }

    /** 그 회사의 저장된 공고 번호와 상태. */
    private Map<String, PostingStatus> collected(String company) {
        String prefix = "https://" + company + ".recruiter.co.kr/career/jobs/";
        return jobPostingRepository.findAll().stream()
                .filter(posting -> posting.getSourceUrl().startsWith(prefix))
                .collect(Collectors.toMap(
                        posting -> posting.getSourceUrl().substring(prefix.length()), JobPosting::getStatus));
    }

    @Test
    @DisplayName("이름표를 더한 회사의 공고를 회사, 제목, 경력, 마감일, 원문 링크로 저장하고 지역과 본문은 비운다")
    void savesPostingsOfAddedCompany() {
        positions(ONE, position(1));
        positions(TWO, position(2));

        crawl(ONE, TWO);

        JobPosting posting = at(ONE, 1);
        assertThat(posting.getCompany().getName()).isEqualTo("지어낸일호");
        assertThat(posting.getTitle()).isEqualTo("지어낸 직무 1");
        assertThat(posting.getExperience()).isEqualTo("경력");
        assertThat(posting.getDeadline()).isEqualTo(LocalDate.of(2099, 3, 31));
        assertThat(posting.getStatus()).isEqualTo(PostingStatus.OPEN);
        assertThat(posting.getRegion()).isNull();
        assertThat(posting.getDescription()).isNull();
        assertThat(at(TWO, 2).getCompany().getName()).isEqualTo("지어낸이호");
        // 회사는 prefix 머리글로 가르고, 접수중인 것만 달라고 한다.
        assertThat(site.postedBodies).allMatch(body -> body.contains("\"IN_SUBMISSION\""));
    }

    @ParameterizedTest(name = "{0} → {1}")
    @DisplayName("경력 조건은 화면의 말로 저장하고, 모르는 값은 비운다")
    @CsvSource(
            delimiter = '|',
            value = {
                "NEW|신입",
                "CAREER|경력",
                "NEW_CAREER|신입/경력",
                "INTERNSHIP|인턴",
                "ANY|경력 무관",
                "FIELD_DIFFERENCE|분야별 상이",
                "NONE|",
                "SOMETHING|"
            })
    void savesExperience(String careerType, String experience) {
        positions(ONE, position(1, "careerType", careerType));

        crawl(ONE);

        assertThat(at(ONE, 1).getExperience()).isEqualTo(experience);
    }

    @Test
    @DisplayName("마감일이 없는 상시채용 공고는 마감일 없이 저장한다")
    void savesPostingWithoutDeadline() {
        Map<String, Object> permanent = position(1, "endDateTime", null);
        permanent.put("recruitmentType", "PERMANENT");
        positions(ONE, permanent);

        crawl(ONE);

        assertThat(at(ONE, 1).getDeadline()).isNull();
    }

    @ParameterizedTest
    @DisplayName("접수중이 아닌 공고는 저장하지 않는다")
    @ValueSource(strings = {"PRE_SUBMISSION", "POST_SUBMISSION"})
    void skipsPostingNotInSubmission(String status) {
        positions(ONE, position(1), position(2, "submissionStatus", status));

        crawl(ONE);

        assertThat(collected(ONE)).containsOnlyKeys("1");
    }

    @Test
    @DisplayName("접수가 마감일보다 먼저 끝난 공고는 마감한다")
    void closesPostingThatEndedEarly() {
        positions(ONE, position(1), position(2));
        crawl(ONE);

        positions(ONE, position(1), position(2, "submissionStatus", "POST_SUBMISSION"));
        crawl(ONE);

        assertThat(collected(ONE)).containsEntry("1", PostingStatus.OPEN).containsEntry("2", PostingStatus.CLOSED);
    }

    @ParameterizedTest
    @DisplayName("인재풀은 저장하지 않는다")
    @ValueSource(
            strings = {
                "지어낸 인재풀 등록",
                "상시채용(인재DB)",
                "지어낸 인재 db",
                "지어낸 인력풀",
                "Madeup Talent Pool",
                "지어낸 인재 Pool",
                "지어낸 인재POOL 등록",
                "[인재풀] 운영 직무"
            })
    void skipsTalentPool(String title) {
        positions(ONE, position(1), position(2, "title", title));

        crawl(ONE);

        assertThat(collected(ONE)).containsOnlyKeys("1");
    }

    @ParameterizedTest
    @DisplayName("인재를 뽑는 보통 공고는 저장한다")
    @ValueSource(
            strings = {
                "12월 부문별 인재모집",
                "신입 인재 모집",
                "경력사원 상시채용",
                "지어낸 DB 관리 인재",
                "지어낸 Pool 관리 인재 모집",
                "Pool 운영 담당 신입 인재 채용",
                "지어낸 인재 Pool 운영 담당자 채용",
                "지어낸 인재풀 관리 직무",
                "지어낸 인재POOL 담당 채용",
                "지어낸 인재DB 매니저 채용"
            })
    void savesOrdinaryPosting(String title) {
        positions(ONE, position(1, "title", title), position(2));

        crawl(ONE);
        crawl(ONE);

        assertThat(collected(ONE)).containsOnlyKeys("1", "2").containsEntry("1", PostingStatus.OPEN);
    }

    @Test
    @DisplayName("두 번 돌려도 공고가 늘지 않는다")
    void doesNotDuplicate() {
        positions(ONE, position(1), position(2));

        crawl(ONE);
        crawl(ONE);

        assertThat(collected(ONE)).containsOnlyKeys("1", "2");
    }

    @Test
    @DisplayName("한 회사가 실패하거나 꺼져도 다른 회사의 공고는 마감하지 않고, 실패하거나 꺼진 회사의 공고도 그대로다")
    void failureOrDisabledCompanyStaysAlone() {
        positions(ONE, position(1));
        positions(TWO, position(1), position(2));
        crawl(ONE, TWO);

        site.post(LIST, ONE + ".recruiter.co.kr", 1, 500, "");
        positions(TWO, position(2));
        crawl(ONE, TWO);

        assertThat(collected(ONE)).containsEntry("1", PostingStatus.OPEN);
        assertThat(collected(TWO)).containsEntry("1", PostingStatus.CLOSED).containsEntry("2", PostingStatus.OPEN);

        positions(ONE, position(3));
        crawl(TWO);

        assertThat(collected(ONE)).containsOnlyKeys("1").containsEntry("1", PostingStatus.OPEN);
    }

    @Test
    @DisplayName("여러 쪽이면 모두 읽는다")
    void readsEveryPage() {
        List<Map<String, Object>> first = IntStream.rangeClosed(1, 100)
                .mapToObj(MidasCollectorTest::position)
                .toList();
        page(ONE, 1, 101, first);
        page(ONE, 2, 101, List.of(position(101)));

        crawl(ONE);

        assertThat(collected(ONE)).hasSize(101);
    }

    @ParameterizedTest(name = "전체 {0} → {1}, 둘째 쪽 공고 {2}")
    @DisplayName("읽는 사이에 목록이 바뀌어 다 받지 못한 회차는 마감하지 않는다")
    @CsvSource({"101, 102, 101", "101, 101, 100", "102, 101, 101"})
    void doesNotCloseWhenListChangedWhileReading(int firstTotal, int secondTotal, int secondNumber) {
        positions(ONE, position(999));
        crawl(ONE);

        List<Map<String, Object>> first = IntStream.rangeClosed(1, 100)
                .mapToObj(MidasCollectorTest::position)
                .toList();
        page(ONE, 1, firstTotal, first);
        page(ONE, 2, secondTotal, List.of(position(secondNumber)));
        crawl(ONE);

        assertThat(collected(ONE)).containsEntry("999", PostingStatus.OPEN);
    }

    @Test
    @DisplayName("모르는 접수 상태가 섞이면 아는 공고는 저장하고 그 회차는 마감하지 않는다")
    void doesNotCloseWithUnknownStatus() {
        positions(ONE, position(999));
        crawl(ONE);

        positions(ONE, position(1), position(2, "submissionStatus", "SOMETHING"));
        crawl(ONE);

        assertThat(collected(ONE))
                .containsOnlyKeys("999", "1")
                .containsEntry("999", PostingStatus.OPEN)
                .containsEntry("1", PostingStatus.OPEN);
    }

    @ParameterizedTest
    @DisplayName("응답 모양이 다르면 저장도 마감도 하지 않는다")
    @ValueSource(
            strings = {
                "<html></html>",
                "{}",
                "{\"list\":[]}",
                "{\"pagination\":{\"totalCount\":1},\"list\":[{\"title\":\"지어낸 직무\",\"submissionStatus\":\"IN_SUBMISSION\"}]}",
                "{\"pagination\":{\"totalCount\":1},\"list\":[{\"positionSn\":5,\"title\":\"지어낸 직무\"}]}"
            })
    void doesNothingWithUnknownResponse(String response) {
        positions(ONE, position(1));
        crawl(ONE);

        site.post(LIST, ONE + ".recruiter.co.kr", 1, 200, response);
        crawl(ONE);

        assertThat(collected(ONE)).containsOnlyKeys("1").containsEntry("1", PostingStatus.OPEN);
    }

    @Test
    @DisplayName("원문 읽는 법은 없고, 목록의 회사는 모두 꺼져 있다")
    void hasNoBodyReader() {
        assertThat(collectors)
                .filteredOn(collector -> collector.key().startsWith("midas-"))
                .isNotEmpty()
                .noneMatch(PostingCollector::readsBody);
    }
}
