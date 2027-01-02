package com.back.domain.posting.crawl;

import static org.assertj.core.api.Assertions.assertThat;

import com.back.domain.posting.entity.JobPosting;
import com.back.domain.posting.entity.PostingStatus;
import com.back.domain.posting.repository.CompanyRepository;
import com.back.domain.posting.repository.JobPostingRepository;
import com.back.domain.posting.repository.PostingRequirementRepository;
import com.back.domain.reference.repository.RegionRepository;
import com.back.support.TestcontainersConfiguration;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import jakarta.persistence.EntityManager;
import java.time.Clock;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.context.properties.bind.Bindable;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.core.env.Environment;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.annotation.Transactional;

/** 설정에 적은 회사가 수집기가 되는지, 회사끼리 서로 영향이 없는지 본다. 실제 API 는 부르지 않는다. */
@SpringBootTest(
        properties = {"app.crawl.greenhouse.addedboard.company=더한회사", "app.crawl.lever.addedsite.company=더한레버회사"})
@ActiveProfiles("test")
@Import(TestcontainersConfiguration.class)
@Transactional
class AtsCollectorsTest {

    private static final String GREENHOUSE = "https://boards-api.greenhouse.io/v1/boards/addedboard/jobs";
    private static final String LEVER = "https://api.lever.co/v0/postings/addedsite?mode=json&limit=50&skip=0";
    private static final String GREENHOUSE_LINK = "https://job-boards.greenhouse.io/addedboard/jobs/1";
    private static final String LEVER_LINK = "https://jobs.lever.co/addedsite/";

    private static final Set<String> TEST_KEYS = Set.of("greenhouse-addedboard", "lever-addedsite");

    @Autowired
    private List<PostingCollector> collectors;

    @Autowired
    private CrawlProperties configured;

    @Autowired
    private CompanyRepository companyRepository;

    @Autowired
    private RegionRepository regionRepository;

    @Autowired
    private PostingRequirementRepository requirementRepository;

    @Autowired
    private Clock clock;

    @Autowired
    private TakedownService takedownService;

    @Autowired
    private PostingCloser closer;

    @Autowired
    private PostingChangeNotifier notifier;

    @Autowired
    private JobPostingRepository jobPostingRepository;

    @Autowired
    private EntityManager entityManager;

    @Autowired
    private Environment environment;

    private final FakeSite site = new FakeSite();

    AtsCollectorsTest() {
        for (String host : List.of("boards-api.greenhouse.io", "api.lever.co")) {
            site.put("https://" + host + "/robots.txt", 200, "text/plain", null, "User-agent: *\nAllow: /\n");
        }
        greenhouse();
        lever(1);
    }

    private void greenhouse() {
        site.put(
                GREENHOUSE,
                200,
                "application/json",
                null,
                "{\"jobs\":[{\"title\":\"지어낸 직무\",\"location\":{\"name\":\"Seoul\"},\"absolute_url\":\""
                        + GREENHOUSE_LINK
                        + "\"}],\"meta\":{\"total\":1}}");
    }

    private void lever(int number) {
        site.put(
                LEVER,
                200,
                "application/json",
                null,
                "[{\"id\":\"a%1$d\",\"text\":\"지어낸 직무\",\"country\":\"KR\",\"hostedUrl\":\"%2$s%1$d\"}]"
                        .formatted(number, LEVER_LINK));
    }

    private void crawl(Map<String, CrawlProperties.Collector> enabled, List<String> blocked) {
        run(
                collectors.stream()
                        .filter(collector -> collector.key().contains("added"))
                        .toList(),
                enabled,
                blocked);
    }

    private void run(
            List<PostingCollector> selected, Map<String, CrawlProperties.Collector> enabled, List<String> blocked) {
        CrawlProperties properties = new CrawlProperties("", "team@jobs.example", enabled, blocked, List.of());
        new CrawlRunner(
                        selected,
                        properties,
                        site,
                        new RequestThrottle(() -> 0L, duration -> {}),
                        // 내린 회사는 저장기가 거른다.
                        new PostingSaver(
                                jobPostingRepository,
                                companyRepository,
                                regionRepository,
                                requirementRepository,
                                properties,
                                clock,
                                event -> {},
                                entityManager),
                        closer,
                        notifier,
                        new CrawlMetrics(new SimpleMeterRegistry()))
                .run("all");
        entityManager.flush();
        entityManager.clear();
    }

    private static Map<String, CrawlProperties.Collector> on(boolean greenhouse, boolean lever) {
        return Map.of(
                "greenhouse-addedboard", new CrawlProperties.Collector(greenhouse),
                "lever-addedsite", new CrawlProperties.Collector(lever));
    }

    private PostingStatus statusOf(String url) {
        return jobPostingRepository
                .findByOwnerUserIdIsNullAndSourceUrl(url)
                .map(JobPosting::getStatus)
                .orElse(null);
    }

    @Test
    @DisplayName("설정에 이름표와 회사 이름을 더하면 그 회사 공고가 모인다")
    void addedCompanyIsCollected() {
        crawl(on(true, true), List.of());

        assertThat(statusOf(GREENHOUSE_LINK)).isEqualTo(PostingStatus.OPEN);
        assertThat(statusOf(LEVER_LINK + 1)).isEqualTo(PostingStatus.OPEN);
    }

    @Test
    @DisplayName("처음 넣은 9곳은 수집기 이름, 회사 이름, 링크 앞부분이 그대로다")
    void keepsFirstNineCompanies() {
        assertThat(companyNames("greenhouse"))
                .containsEntry("furiosaai", "퓨리오사AI")
                .containsEntry("seoulrobotics", "서울로보틱스")
                .containsEntry("moloco", "몰로코")
                .containsEntry("casetify", "케이스티파이")
                .containsEntry("sendbird", "센드버드")
                .containsEntry("coupang", "쿠팡");
        assertThat(companyNames("lever"))
                .containsEntry("zoyi", "채널톡")
                .containsEntry("matchgroup", "매치그룹")
                .containsEntry("hypebeast", "하입비스트");
        assertThat(companyPrefixes())
                .containsEntry("greenhouse-furiosaai", "https://furiosa.ai/careers?gh_jid=")
                .containsEntry("greenhouse-seoulrobotics", "https://job-boards.greenhouse.io/seoulrobotics/jobs/")
                .containsEntry("greenhouse-moloco", "https://job-boards.greenhouse.io/moloco/jobs/")
                .containsEntry("greenhouse-casetify", "https://job-boards.greenhouse.io/casetify/jobs/")
                .containsEntry("greenhouse-sendbird", "https://sendbird.com/careers?gh_jid=")
                .containsEntry("greenhouse-coupang", "https://www.coupang.jobs/en/jobs/?gh_jid=")
                .containsEntry("lever-zoyi", "https://jobs.lever.co/zoyi/")
                .containsEntry("lever-matchgroup", "https://jobs.lever.co/matchgroup/")
                .containsEntry("lever-hypebeast", "https://jobs.lever.co/hypebeast/");
    }

    @Test
    @DisplayName("목록의 회사는 모두 꺼져 있고 원문 링크 앞부분이 겹치지 않는다")
    void listedCompaniesAreTurnedOffAndDoNotOverlap() {
        Map<String, String> prefixes = companyPrefixes();

        assertThat(prefixes.keySet()).noneMatch(configured::isEnabled);
        assertThat(prefixes.values())
                .allSatisfy(prefix -> assertThat(prefixes.values())
                        .filteredOn(other -> other.startsWith(prefix))
                        .hasSize(1));
    }

    /** 이 테스트가 더한 회사를 뺀, 회사 목록 파일의 수집기의 이름과 링크 앞부분. */
    private Map<String, String> companyPrefixes() {
        return collectors.stream()
                .filter(collector -> collector.key().matches("(greenhouse|lever|midas|workday|html)-.*"))
                .filter(collector -> !TEST_KEYS.contains(collector.key()))
                .collect(Collectors.toMap(PostingCollector::key, PostingCollector::urlPrefix));
    }

    private Map<String, String> companyNames(String system) {
        return Binder.get(environment)
                .bind("app.crawl." + system, Bindable.mapOf(String.class, AtsCollectors.Board.class))
                .get()
                .entrySet()
                .stream()
                .collect(Collectors.toMap(
                        Map.Entry::getKey, entry -> entry.getValue().company()));
    }

    @Test
    @DisplayName("쿠팡은 한국 공고 356건이 상한에 잘리지 않고 모이며, 두 번 돌려도 늘지 않는다")
    void collectsEveryCoupangPosting() {
        String link = "https://www.coupang.jobs/en/jobs/?gh_jid=";
        String jobs = IntStream.range(0, 667)
                .mapToObj(i -> """
                        {"title":"지어낸 직무","location":{"name":"%s"},"absolute_url":"%s%d"}""".formatted(i < 356 ? "Seoul, South Korea" : "Taipei, Taiwan", link, i))
                .collect(Collectors.joining(","));
        site.put(
                "https://boards-api.greenhouse.io/v1/boards/coupang/jobs",
                200,
                "application/json",
                null,
                "{\"jobs\":[" + jobs + "],\"meta\":{\"total\":667}}");
        List<PostingCollector> coupang = collectors.stream()
                .filter(collector -> collector.key().equals("greenhouse-coupang"))
                .toList();
        Map<String, CrawlProperties.Collector> enabled =
                Map.of("greenhouse-coupang", new CrawlProperties.Collector(true));

        run(coupang, enabled, List.of());
        run(coupang, enabled, List.of());

        assertThat(jobPostingRepository.findAll())
                .filteredOn(posting -> posting.getSourceUrl().startsWith(link))
                .hasSize(356)
                .allSatisfy(posting -> {
                    assertThat(posting.getCompany().getName()).isEqualTo("쿠팡");
                    assertThat(posting.getStatus()).isEqualTo(PostingStatus.OPEN);
                    assertThat(posting.getDescription()).isNull();
                });
    }

    @Test
    @DisplayName("한 회사가 실패해도 다른 회사는 돌고, 실패한 회사의 공고는 마감하지 않는다")
    void failureStaysInOneCompany() {
        crawl(on(true, true), List.of());

        site.status(GREENHOUSE, 500);
        lever(2);
        crawl(on(true, true), List.of());

        assertThat(statusOf(LEVER_LINK + 2)).isEqualTo(PostingStatus.OPEN);
        assertThat(statusOf(LEVER_LINK + 1)).isEqualTo(PostingStatus.CLOSED);
        assertThat(statusOf(GREENHOUSE_LINK)).isEqualTo(PostingStatus.OPEN);
    }

    @Test
    @DisplayName("꺼진 회사는 요청하지 않고 마감하지도 않는다")
    void disabledCompanyIsLeftAlone() {
        crawl(on(true, true), List.of());

        lever(2);
        crawl(on(true, false), List.of());

        assertThat(statusOf(LEVER_LINK + 1)).isEqualTo(PostingStatus.OPEN);
        assertThat(statusOf(LEVER_LINK + 2)).isNull();
    }

    @Test
    @DisplayName("내려 달라고 하면 모은 공고를 내리고 다시 모으지 않는다")
    void takesDownAndDoesNotCollectAgain() {
        crawl(on(true, true), List.of());

        takedownService.takeDown("(주)더한회사", false);
        entityManager.flush();
        assertThat(statusOf(GREENHOUSE_LINK)).isNull();

        crawl(on(true, true), List.of("(주)더한회사"));

        assertThat(statusOf(GREENHOUSE_LINK)).isNull();
        assertThat(statusOf(LEVER_LINK + 1)).isEqualTo(PostingStatus.OPEN);
    }
}
