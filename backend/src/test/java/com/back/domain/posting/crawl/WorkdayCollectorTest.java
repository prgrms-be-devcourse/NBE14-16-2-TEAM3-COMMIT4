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
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.json.JsonMapper;

/** 지어낸 응답으로 워크데이 수집기를 끝까지 돌려 DB 를 본다. 실제 사이트는 부르지 않는다. */
@SpringBootTest(
        properties = {
            "app.crawl.workday.madeupone.company=지어낸일호",
            "app.crawl.workday.madeupone.link-prefix=https://madeupone.wd3.myworkdayjobs.com/Careers/job/",
            "app.crawl.workday.madeuptwo.company=지어낸이호",
            "app.crawl.workday.madeuptwo.link-prefix=https://madeuptwo.wd1.myworkdayjobs.com/Careers/job/"
        })
@ActiveProfiles("test")
@Import(TestcontainersConfiguration.class)
@Transactional
class WorkdayCollectorTest {

    private static final String ONE = "madeupone";
    private static final String TWO = "madeuptwo";
    private static final String ALL = "{}";
    private static final String KOREA_ONLY = "{\"locationCountry\":[\"kr-id\"]}";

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

    WorkdayCollectorTest() {
        for (String company : List.of(ONE, TWO)) {
            site.put(
                    host(company) + "/robots.txt",
                    200,
                    "text/plain",
                    null,
                    "User-agent: *\nDisallow: /refreshFacet/\n");
        }
    }

    private static String host(String company) {
        return "https://" + company + (company.equals(ONE) ? ".wd3" : ".wd1") + ".myworkdayjobs.com";
    }

    private static String api(String company) {
        return host(company) + "/wday/cxs/" + company + "/Careers";
    }

    private static String link(String company, int number) {
        return host(company) + "/Careers/job/Seoul/Madeup_R" + number;
    }

    private static Map<String, Object> posting(int number) {
        return posting(number, "지어낸 직무 " + number, "Seoul, South Korea");
    }

    private static Map<String, Object> posting(int number, String title, String locations) {
        Map<String, Object> posting = new LinkedHashMap<>();
        posting.put("title", title);
        posting.put("externalPath", "/job/Seoul/Madeup_R" + number);
        posting.put("locationsText", locations);
        posting.put("postedOn", "Posted Today");
        return posting;
    }

    private static Map<String, Object> value(String name, String id, int count) {
        return Map.of("descriptor", name, "id", id, "count", count);
    }

    /** 근무지 필터 묶음 안에 나라 필터가 든 모양. */
    private static List<Object> facets(List<Object> countries, List<Object> cities) {
        return List.of(Map.of(
                "facetParameter",
                "locationMainGroup",
                "values",
                List.of(
                        Map.of("facetParameter", "locationCountry", "values", countries),
                        Map.of("facetParameter", "locations", "values", cities))));
    }

    private void answer(String company, String filter, int offset, int total, List<Object> facets, Object postings) {
        site.search(
                api(company) + "/jobs",
                filter,
                offset,
                200,
                json.writeValueAsString(Map.of("total", total, "jobPostings", postings, "facets", facets)));
    }

    /** 다른 나라 공고 100건과 한국 공고들이 있는 회사. */
    @SafeVarargs
    private void company(String company, Map<String, Object>... korean) {
        company(company, Arrays.asList(korean));
    }

    private void company(String company, List<Map<String, Object>> korean) {
        List<Object> countries = new ArrayList<>();
        countries.add(value("Germany", "de-id", 100));
        List<Object> cities = new ArrayList<>();
        cities.add(value("Berlin", "berlin-id", 100));
        if (!korean.isEmpty()) {
            countries.add(value("Korea, Republic of", "kr-id", korean.size()));
            cities.add(value("Suwon-si, Gyeonggi-do, South Korea", "city-id", korean.size()));
        }
        Map<String, Object> foreign = posting(9000, "지어낸 해외 직무", "Berlin");
        answer(company, ALL, 0, 100 + korean.size(), facets(countries, cities), List.of(foreign));
        for (int offset = 0; offset < korean.size(); offset += 20) {
            // 둘째 쪽부터는 총수를 0 으로 준다.
            answer(
                    company,
                    KOREA_ONLY,
                    offset,
                    offset == 0 ? korean.size() : 0,
                    List.of(),
                    korean.subList(offset, Math.min(offset + 20, korean.size())));
        }
    }

    private void crawl(String... enabled) {
        CrawlProperties properties = new CrawlProperties(
                "",
                "team@jobs.example",
                Arrays.stream(enabled)
                        .collect(Collectors.toMap(
                                name -> "workday-" + name, name -> new CrawlProperties.Collector(true))),
                List.of(),
                List.of());
        new CrawlRunner(
                        collectors.stream()
                                .filter(collector -> collector.key().startsWith("workday-madeup"))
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

    private JobPosting at(String company, int number) {
        return jobPostingRepository
                .findByOwnerUserIdIsNullAndSourceUrl(link(company, number))
                .orElseThrow();
    }

    /** 그 회사의 저장된 공고 번호와 상태. */
    private Map<String, PostingStatus> collected(String company) {
        String prefix = host(company) + "/Careers/job/Seoul/Madeup_R";
        return jobPostingRepository.findAll().stream()
                .filter(posting -> posting.getSourceUrl().startsWith(prefix))
                .collect(Collectors.toMap(
                        posting -> posting.getSourceUrl().substring(prefix.length()), JobPosting::getStatus));
    }

    @Test
    @DisplayName("이름표를 더한 회사의 한국 공고만 회사, 제목, 지역, 원문 링크로 저장하고 본문은 비운다")
    void savesKoreanPostingsOfAddedCompany() {
        company(ONE, posting(1));
        company(TWO, posting(2, "지어낸 직무 2", "3 Locations"));

        crawl(ONE, TWO);

        JobPosting posting = at(ONE, 1);
        assertThat(posting.getCompany().getName()).isEqualTo("지어낸일호");
        assertThat(posting.getTitle()).isEqualTo("지어낸 직무 1");
        assertThat(posting.getRegion().getName()).isEqualTo("서울");
        assertThat(posting.getExperience()).isNull();
        assertThat(posting.getDeadline()).isNull();
        assertThat(posting.getDescription()).isNull();
        assertThat(posting.getStatus()).isEqualTo(PostingStatus.OPEN);
        // 근무지가 여럿이면 어디인지 알 수 없어 지역을 비운다.
        assertThat(at(TWO, 2).getRegion()).isNull();
        assertThat(collected(ONE)).containsOnlyKeys("1");
    }

    @Test
    @DisplayName("두 번 돌려도 늘지 않고, 목록에서 빠진 공고는 마감한다")
    void doesNotDuplicateAndClosesMissing() {
        company(ONE, posting(1), posting(2));
        crawl(ONE);
        crawl(ONE);
        assertThat(collected(ONE)).containsOnlyKeys("1", "2");

        company(ONE, posting(2));
        crawl(ONE);

        assertThat(collected(ONE)).containsEntry("1", PostingStatus.CLOSED).containsEntry("2", PostingStatus.OPEN);
    }

    @Test
    @DisplayName("20건이 넘으면 끝까지 읽는다")
    void readsEveryPage() {
        company(
                ONE,
                IntStream.rangeClosed(1, 45)
                        .mapToObj(WorkdayCollectorTest::posting)
                        .toList());

        crawl(ONE);

        assertThat(collected(ONE)).hasSize(45);
    }

    @ParameterizedTest(name = "둘째 쪽 {0}")
    @DisplayName("목록을 다 받지 못한 회차는 마감하지 않는다")
    @ValueSource(strings = {"empty", "repeated", "error"})
    void doesNotCloseWhenListIsIncomplete(String secondPage) {
        company(ONE, posting(999));
        crawl(ONE);

        company(
                ONE,
                IntStream.rangeClosed(1, 21)
                        .mapToObj(WorkdayCollectorTest::posting)
                        .toList());
        switch (secondPage) {
            case "empty" -> answer(ONE, KOREA_ONLY, 20, 0, List.of(), List.of());
            case "repeated" -> answer(ONE, KOREA_ONLY, 20, 0, List.of(), List.of(posting(20)));
            default -> site.search(api(ONE) + "/jobs", KOREA_ONLY, 20, 500, "");
        }
        crawl(ONE);

        assertThat(collected(ONE)).containsEntry("999", PostingStatus.OPEN);
    }

    @Test
    @DisplayName("한 회사가 실패하거나 꺼져도 그 회사의 공고는 마감하지 않고 다른 회사는 돈다")
    void failureOrDisabledCompanyStaysAlone() {
        company(ONE, posting(1));
        company(TWO, posting(1), posting(2));
        crawl(ONE, TWO);

        site.search(api(ONE) + "/jobs", ALL, 0, 500, "");
        company(TWO, posting(2));
        crawl(ONE, TWO);

        assertThat(collected(ONE)).containsEntry("1", PostingStatus.OPEN);
        assertThat(collected(TWO)).containsEntry("1", PostingStatus.CLOSED).containsEntry("2", PostingStatus.OPEN);

        company(ONE, posting(3));
        crawl(TWO);

        assertThat(collected(ONE)).containsOnlyKeys("1").containsEntry("1", PostingStatus.OPEN);
    }

    @Test
    @DisplayName("나라 필터에 한국이 없어지면 있던 한국 공고를 마감하고 해외 공고는 저장하지 않는다")
    void closesWhenCountryFilterHasNoKorea() {
        company(ONE, posting(1));
        crawl(ONE);

        company(ONE);
        crawl(ONE);

        assertThat(collected(ONE)).containsExactly(Map.entry("1", PostingStatus.CLOSED));
        assertThat(jobPostingRepository.findAll())
                .noneMatch(posting -> posting.getTitle().equals("지어낸 해외 직무"));
    }

    @Test
    @DisplayName("나라를 알 수 있는 필터가 없으면 마감하지 않는다")
    void doesNotCloseWithoutCountryFilter() {
        company(ONE, posting(1));
        crawl(ONE);

        answer(ONE, ALL, 0, 1, List.of(), List.of(posting(9000, "지어낸 해외 직무", "Berlin")));
        crawl(ONE);

        assertThat(collected(ONE)).containsEntry("1", PostingStatus.OPEN);
    }

    @Test
    @DisplayName("필터 이름이 달라도 한국 값을 찾고, 북한과 근무지 값은 고르지 않는다")
    void findsKoreaUnderOtherFilterName() {
        List<Object> facets = List.of(Map.of(
                "facetParameter",
                "Country",
                "values",
                List.of(
                        value("Korea, Democratic People's Republic of", "north-id", 1),
                        value("Seoul, South Korea", "city-id", 1),
                        value("Korea, Republic of", "south-id", 1))));
        answer(ONE, ALL, 0, 100, facets, List.of());
        answer(ONE, "{\"Country\":[\"south-id\"]}", 0, 1, List.of(), List.of(posting(1)));

        crawl(ONE);

        assertThat(collected(ONE)).containsOnlyKeys("1");
    }

    @Test
    @DisplayName("필터가 먹지 않아 전체 목록이 오면 저장하지 않는다")
    void savesNothingWhenFilterIsIgnored() {
        List<Object> facets = facets(List.of(value("Korea, Republic of", "kr-id", 1)), List.of());
        List<Object> everything = List.of(posting(1), posting(9000, "지어낸 해외 직무", "Berlin"));
        answer(ONE, ALL, 0, 2, facets, everything);
        answer(ONE, KOREA_ONLY, 0, 2, List.of(), everything);

        crawl(ONE);

        assertThat(collected(ONE)).isEmpty();
        assertThat(jobPostingRepository.findAll())
                .noneMatch(posting -> posting.getTitle().equals("지어낸 해외 직무"));
    }

    @Test
    @DisplayName("인재풀은 저장하지 않는다")
    void skipsTalentPool() {
        company(ONE, posting(1), posting(2, "지어낸 Talent Pool", "Seoul"));

        crawl(ONE);

        assertThat(collected(ONE)).containsOnlyKeys("1");
    }

    @Test
    @DisplayName("목록을 모을 때는 상세를 부르지 않고, 원문은 상세의 설명을 글로 바꿔 읽는다")
    void readsBodyOnlyWhenAsked() {
        company(ONE, posting(1));
        crawl(ONE);
        assertThat(site.requested).noneMatch(url -> url.contains("/Careers/job/"));

        site.put(
                api(ONE) + "/job/Seoul/Madeup_R1",
                200,
                "application/json",
                null,
                json.writeValueAsString(
                        Map.of("jobPostingInfo", Map.of("jobDescription", "<p>지어낸 요건</p><ul><li>항목</li></ul>"))));
        PostingCollector collector = collectors.stream()
                .filter(found -> found.key().equals("workday-" + ONE))
                .findFirst()
                .orElseThrow();
        CrawlSession session = new CrawlSession(
                site, new RequestThrottle(() -> 0L, duration -> {}), collector.hosts(), "team@jobs.example");

        assertThat(collector.readsBody()).isTrue();
        assertThat(collector.readBody(session, link(ONE, 1))).contains("지어낸 요건\n- 항목");
    }

    @Test
    @DisplayName("나라 필터가 없고 도시만 있으면 한국 도시를 모두 걸어 모은다")
    void collectsByKoreanCitiesWithoutCountryFilter() {
        List<Object> facets = List.of(Map.of(
                "facetParameter",
                "locations",
                "values",
                List.of(
                        value("Berlin", "berlin-id", 5),
                        value("Seoul", "seoul-id", 1),
                        value("(Asia) Camp Madeup-Korea, South \u00a0", "camp-id", 1))));
        answer(ONE, ALL, 0, 7, facets, List.of(posting(9000, "지어낸 해외 직무", "Berlin")));
        answer(ONE, "{\"locations\":[\"seoul-id\",\"camp-id\"]}", 0, 2, List.of(), List.of(posting(1), posting(2)));

        crawl(ONE);

        assertThat(collected(ONE)).containsOnlyKeys("1", "2");
    }

    @Test
    @DisplayName("한국 값이 여러 필터에 있으면 나라 필터의 것을 건다")
    void prefersCountryFilter() {
        List<Object> facets = List.of(
                Map.of("facetParameter", "locationHierarchy1", "values", List.of(value("South Korea", "part-id", 1))),
                Map.of(
                        "facetParameter",
                        "locationCountry",
                        "values",
                        List.of(value("Korea, Republic of", "kr-id", 2))));
        answer(ONE, ALL, 0, 100, facets, List.of());
        answer(ONE, KOREA_ONLY, 0, 2, List.of(), List.of(posting(1), posting(2)));

        crawl(ONE);

        assertThat(collected(ONE)).containsOnlyKeys("1", "2");
    }

    private static Map<String, Object> facet(String name, Object... values) {
        return Map.of("facetParameter", name, "values", List.of(values));
    }

    private static String cities(String... ids) {
        return "{\"locations\":[\"" + String.join("\",\"", ids) + "\"]}";
    }

    /** 나라 필터가 없고 도시만 있는 회사. 첫 쪽에는 해외 공고만 있다. */
    private void cityCompany(List<Object> facets) {
        answer(ONE, ALL, 0, 100, facets, List.of(posting(9000, "지어낸 해외 직무", "Berlin")));
    }

    /** 서울과 부산에 공고가 하나씩 있는 상태로 만든다. */
    private void collectSeoulAndBusan() {
        cityCompany(List.of(facet("locations", value("Seoul", "seoul-id", 1), value("Busan", "busan-id", 1))));
        answer(ONE, cities("seoul-id", "busan-id"), 0, 2, List.of(), List.of(posting(1), posting(2)));
        crawl(ONE);
        assertThat(collected(ONE)).containsOnlyKeys("1", "2");
    }

    private void assertUntouched() {
        assertThat(collected(ONE))
                .containsOnlyKeys("1", "2")
                .containsEntry("1", PostingStatus.OPEN)
                .containsEntry("2", PostingStatus.OPEN);
    }

    @ParameterizedTest(name = "{0}")
    @DisplayName("도시나 일부 근무지 필터뿐인데 한국 값이 하나도 없으면 있던 공고를 마감하지 않는다")
    @ValueSource(strings = {"locations", "locationHierarchy1"})
    void keepsPostingsWhenNoKoreanValueWithoutCountryFilter(String name) {
        collectSeoulAndBusan();

        cityCompany(List.of(
                facet(name, value("Madeup City", "unknown-id", 2)),
                facet("locations", value("Berlin", "berlin-id", 5))));
        crawl(ONE);

        assertUntouched();
    }

    @Test
    @DisplayName("한국 도시가 일부 보이는 평소 회차는 빠진 공고를 마감한다")
    void closesWhenSomeKoreanCitiesRemain() {
        collectSeoulAndBusan();

        cityCompany(List.of(facet("locations", value("Seoul", "seoul-id", 1))));
        answer(ONE, cities("seoul-id"), 0, 1, List.of(), List.of(posting(1)));
        crawl(ONE);

        assertThat(collected(ONE)).containsEntry("1", PostingStatus.OPEN).containsEntry("2", PostingStatus.CLOSED);
    }

    static List<Map<String, Object>> badValues() {
        return List.of(
                value("", "blank-id", 1),
                Map.of("id", "nameless-id", "count", 1),
                Map.of("descriptor", 7, "id", "number-id", "count", 1));
    }

    @ParameterizedTest
    @DisplayName("이름이 비었거나 모양이 틀린 값이 섞인 회차는 마감하지 않는다")
    @MethodSource("badValues")
    void keepsPostingsWhenFacetValueIsBroken(Map<String, Object> bad) {
        collectSeoulAndBusan();

        cityCompany(List.of(facet("locations", value("Seoul", "seoul-id", 1), bad)));
        answer(ONE, cities("seoul-id"), 0, 1, List.of(), List.of(posting(1)));
        crawl(ONE);

        assertUntouched();
    }

    @ParameterizedTest
    @DisplayName("나라 필터에 모양이 틀린 값이 있고 한국이 없으면 마감하지 않는다")
    @MethodSource("badValues")
    void keepsPostingsWhenCountryValueIsBroken(Map<String, Object> bad) {
        company(ONE, posting(1), posting(2));
        crawl(ONE);

        cityCompany(List.of(facet("locationCountry", value("Germany", "de-id", 100), bad)));
        crawl(ONE);

        assertUntouched();
    }

    @ParameterizedTest(name = "필터 {0}건, 조회 {1}건")
    @DisplayName("값이 하나면 필터의 건수와 조회 건수가 다를 때 저장도 마감도 하지 않는다")
    @CsvSource({"7, 3", "1, 3", "3, 0"})
    void changesNothingWhenSingleCountDiffers(int filterCount, int received) {
        company(ONE, posting(1), posting(2));
        crawl(ONE);

        cityCompany(facets(List.of(value("Korea, Republic of", "kr-id", filterCount)), List.of()));
        answer(
                ONE,
                KOREA_ONLY,
                0,
                received,
                List.of(),
                IntStream.range(0, received)
                        .mapToObj(number -> posting(10 + number))
                        .toList());
        crawl(ONE);

        assertUntouched();
    }

    @ParameterizedTest(name = "전체 {0}건, 조회 {1}건")
    @DisplayName("값이 여럿이면 조회 건수가 가장 큰 건수와 합계 사이가 아니거나 전체와 같을 때 저장도 마감도 하지 않는다")
    @CsvSource({"100, 2", "100, 6", "4, 4"})
    void changesNothingWhenSumCountDoesNotFit(int allTotal, int received) {
        collectSeoulAndBusan();

        List<Object> facets = List.of(facet("locations", value("Seoul", "seoul-id", 3), value("Busan", "busan-id", 2)));
        answer(ONE, ALL, 0, allTotal, facets, List.of());
        answer(
                ONE,
                cities("seoul-id", "busan-id"),
                0,
                received,
                List.of(),
                IntStream.range(0, received)
                        .mapToObj(number -> posting(10 + number))
                        .toList());
        crawl(ONE);

        assertUntouched();
    }

    static List<Map<String, Object>> unusableValues() {
        return List.of(
                Map.of("descriptor", "Seoul", "count", 1),
                Map.of("descriptor", "Seoul", "id", "seoul-id"),
                value("Seoul", "seoul-id", 0));
    }

    @ParameterizedTest
    @DisplayName("고른 값의 ID 나 건수를 쓸 수 없으면 저장도 마감도 하지 않는다")
    @MethodSource("unusableValues")
    void changesNothingWhenChosenValueIsUnusable(Map<String, Object> unusable) {
        collectSeoulAndBusan();

        cityCompany(List.of(facet("locations", unusable)));
        answer(ONE, cities("seoul-id"), 0, 1, List.of(), List.of(posting(10)));
        answer(ONE, cities(""), 0, 1, List.of(), List.of(posting(10)));
        crawl(ONE);

        assertUntouched();
    }

    private static final String PART_ONLY = "{\"locationHierarchy1\":[\"part-id\"]}";

    /** 일부 근무지 필터(part-id)와 서울(seoul-id)에 한국이 있고 건수가 2씩인 회사. */
    private void partAndCityCompany() {
        cityCompany(List.of(
                facet("locationHierarchy1", value("South Korea", "part-id", 2)),
                facet("locations", value("Seoul", "seoul-id", 2))));
    }

    @SafeVarargs
    private void answerFilter(String filter, Map<String, Object>... postings) {
        answer(ONE, filter, 0, postings.length, List.of(), List.of(postings));
    }

    @Test
    @DisplayName("일부 근무지 필터와 도시 필터를 각각 읽어 링크로 합치고, 둘 다에 없는 공고만 마감한다")
    void mergesPartFilterAndCitiesAndClosesMissing() {
        collectSeoulAndBusan();

        partAndCityCompany();
        answerFilter(PART_ONLY, posting(1), posting(3));
        answerFilter(cities("seoul-id"), posting(1), posting(4));
        crawl(ONE);

        assertThat(collected(ONE))
                .containsOnlyKeys("1", "2", "3", "4")
                .containsEntry("1", PostingStatus.OPEN)
                .containsEntry("2", PostingStatus.CLOSED)
                .containsEntry("3", PostingStatus.OPEN)
                .containsEntry("4", PostingStatus.OPEN);
    }

    @Test
    @DisplayName("건수가 같아도 한쪽 필터에만 있는 공고는 마감하지 않는다")
    void keepsPostingSeenOnlyByPartFilter() {
        collectSeoulAndBusan();

        partAndCityCompany();
        answerFilter(PART_ONLY, posting(1), posting(2));
        answerFilter(cities("seoul-id"), posting(1), posting(3));
        crawl(ONE);

        assertThat(collected(ONE))
                .containsOnlyKeys("1", "2", "3")
                .containsEntry("2", PostingStatus.OPEN)
                .containsEntry("3", PostingStatus.OPEN);
    }

    @ParameterizedTest
    @DisplayName("두 필터 중 하나라도 다 읽지 못하면 저장은 하되 마감하지 않는다")
    @ValueSource(strings = {"part", "city"})
    void doesNotCloseWhenOneOfTwoFiltersIsIncomplete(String incomplete) {
        collectSeoulAndBusan();

        partAndCityCompany();
        String shortFilter = incomplete.equals("part") ? PART_ONLY : cities("seoul-id");
        String fullFilter = incomplete.equals("part") ? cities("seoul-id") : PART_ONLY;
        answerFilter(fullFilter, posting(1), posting(3));
        answer(ONE, shortFilter, 0, 2, List.of(), List.of(posting(4)));
        answer(ONE, shortFilter, 20, 0, List.of(), List.of());
        crawl(ONE);

        assertThat(collected(ONE)).containsOnlyKeys("1", "2", "3", "4").containsEntry("2", PostingStatus.OPEN);
    }

    @Test
    @DisplayName("일부 근무지 필터에만 한국이 있고 아는 도시가 없으면 마감하지 않는다")
    void keepsPostingsWhenOnlyPartFilterHasKorea() {
        collectSeoulAndBusan();

        cityCompany(List.of(
                facet("locationHierarchy1", value("South Korea", "part-id", 1)),
                facet("locations", value("Madeup City", "unknown-id", 1))));
        answer(ONE, "{\"locationHierarchy1\":[\"part-id\"]}", 0, 1, List.of(), List.of(posting(3)));
        crawl(ONE);

        assertUntouched();
    }

    @ParameterizedTest
    @DisplayName("나라 필터에 korea 가 든 모르는 표기만 있으면 한국이 없다고 보지 않는다")
    @ValueSource(strings = {"Korea (the Republic of)", "KOREA - South", "대한민국(남한)"})
    void keepsPostingsWhenCountryNameOfKoreaIsUnknown(String name) {
        company(ONE, posting(1), posting(2));
        crawl(ONE);

        cityCompany(List.of(facet("locationCountry", value("Germany", "de-id", 100), value(name, "odd-id", 2))));
        crawl(ONE);

        assertUntouched();
    }

    @ParameterizedTest
    @DisplayName("고른 한국 값 옆에 모르는 한국 표기가 있으면 저장은 하되 마감하지 않는다")
    @ValueSource(strings = {"locationCountry", "locations"})
    void keepsPostingsWhenUnknownKoreaNameIsBesideChosenValue(String chosen) {
        company(ONE, posting(1), posting(2));
        crawl(ONE);

        List<Object> countries = new ArrayList<>(List.of(value("Korea (the Republic of)", "odd-id", 1)));
        if (chosen.equals("locationCountry")) {
            countries.add(value("South Korea", "kr-id", 1));
        }
        cityCompany(facets(countries, List.of(value("Seoul", "seoul-id", 1))));
        answer(ONE, KOREA_ONLY, 0, 1, List.of(), List.of(posting(3)));
        answer(ONE, cities("seoul-id"), 0, 1, List.of(), List.of(posting(3)));
        crawl(ONE);

        assertThat(collected(ONE)).containsOnlyKeys("1", "2", "3").containsEntry("1", PostingStatus.OPEN);
        assertThat(collected(ONE)).containsEntry("2", PostingStatus.OPEN);
    }

    @ParameterizedTest
    @DisplayName("나라 이름의 끝과 가운데 특수 공백은 보통 공백으로 본다")
    @ValueSource(strings = {"South Korea\u00a0", "Korea,\u00a0Republic of", "\u3000대한민국"})
    void readsCountryNameWithSpecialSpaces(String name) {
        company(ONE, posting(1));
        crawl(ONE);

        cityCompany(List.of(facet("locationCountry", value(name, "kr-id", 1))));
        answer(ONE, KOREA_ONLY, 0, 1, List.of(), List.of(posting(2)));
        crawl(ONE);

        assertThat(collected(ONE)).containsEntry("1", PostingStatus.CLOSED).containsEntry("2", PostingStatus.OPEN);
    }

    @ParameterizedTest
    @DisplayName("북한 표기는 모르는 한국 표기로 치지 않아 있던 공고를 마감한다")
    @ValueSource(strings = {"Korea, Democratic People's Republic of", "Korea (North)", "North\u00a0Korea"})
    void closesWhenOnlyNorthKoreaRemains(String name) {
        company(ONE, posting(1));
        crawl(ONE);

        cityCompany(List.of(facet("locationCountry", value(name, "north-id", 1))));
        crawl(ONE);

        assertThat(collected(ONE)).containsExactly(Map.entry("1", PostingStatus.CLOSED));
    }

    @Test
    @DisplayName("나라 필터에 한국이 없어도 일부 근무지 필터에 있고 아는 도시가 없으면 마감하지 않는다")
    void keepsPostingsWhenCountryFilterMissesKoreaOfPartFilter() {
        company(ONE, posting(1), posting(2));
        crawl(ONE);

        cityCompany(List.of(
                facet("locationCountry", value("Germany", "de-id", 100)),
                facet("locationHierarchy1", value("South Korea", "part-id", 1)),
                facet("locations", value("Madeup City", "unknown-id", 1))));
        crawl(ONE);

        assertUntouched();
    }

    @Test
    @DisplayName("일부 근무지 필터의 한국 표기를 모르면 도시로 저장은 하되 마감하지 않는다")
    void keepsPostingsWhenKoreaNameOfPartFilterIsUnknown() {
        collectSeoulAndBusan();

        cityCompany(List.of(
                facet("locationHierarchy1", value("Korea (the Republic of)", "part-id", 2)),
                facet("locations", value("Seoul", "seoul-id", 1))));
        answer(ONE, cities("seoul-id"), 0, 1, List.of(), List.of(posting(3)));
        crawl(ONE);

        assertThat(collected(ONE))
                .containsOnlyKeys("1", "2", "3")
                .containsEntry("1", PostingStatus.OPEN)
                .containsEntry("2", PostingStatus.OPEN);
    }
}
