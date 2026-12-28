package com.back.domain.posting.crawl;

import static org.assertj.core.api.Assertions.assertThat;

import com.back.domain.posting.requirement.RequirementOrganizer;
import com.back.domain.posting.requirement.RequirementOrganizer.Outcome;
import com.back.support.IntegrationTest;
import com.back.support.RequirementFixture;
import com.back.support.RequirementOrganizers;
import com.back.support.ScriptedAiClient;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import jakarta.persistence.EntityManager;
import java.time.Clock;
import java.time.ZoneId;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.context.annotation.Import;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.ObjectMapper;

/** 그린하우스, 레버를 쓰는 회사의 공고 원문을 공고 한 건 API 로 읽어 정리한다. 응답은 지어낸 것이다. */
@IntegrationTest
@Import(RequirementOrganizers.class)
@ExtendWith(OutputCaptureExtension.class)
class CompanyRequirementTest {

    private static final String MARK = "원문표식문장";
    private static final String GOOD = "{\"requirements\": [{\"kind\": \"REQUIRED\", \"content\": \"총무 업무 경험\"}]}";
    private static final String COUPANG = "https://www.coupang.jobs/en/jobs/?gh_jid=";
    private static final String LEVER_API = "https://api.lever.co/v0/postings/sample/";
    private static final String GREENHOUSE_API = "https://boards-api.greenhouse.io/v1/boards/sample/jobs/";

    @Autowired
    private RequirementOrganizers organizers;

    @Autowired
    private EntityManager entityManager;

    @Autowired
    private TransactionTemplate transaction;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private StringRedisTemplate redis;

    private final FakeSite site = new FakeSite();
    private final ScriptedAiClient aiClient = new ScriptedAiClient();
    private final SimpleMeterRegistry meters = new SimpleMeterRegistry();
    private final ObjectMapper objectMapper = new ObjectMapper();
    private final String leverId = UUID.randomUUID().toString();
    private final String number = String.valueOf(System.nanoTime());
    private RequirementFixture fixture;

    @BeforeEach
    void setUp() {
        fixture = new RequirementFixture(entityManager, transaction, jdbcTemplate);
        for (String host : List.of("api.lever.co", "boards-api.greenhouse.io")) {
            site.put("https://" + host + "/robots.txt", 200, "text/plain", null, "User-agent: *\nDisallow: /embed/\n");
        }
        forget();
    }

    @AfterEach
    void cleanUp() {
        fixture.cleanUp();
        forget();
    }

    private void forget() {
        redis.delete(redis.keys("requirement:*"));
    }

    private PostingBodyReader reader(List<String> blocked) {
        Map<String, CrawlProperties.Collector> enabled = Map.of(
                "lever-sample", new CrawlProperties.Collector(true),
                "greenhouse-sample", new CrawlProperties.Collector(true));
        return new PostingBodyReader(
                List.of(
                        new LeverCollector("sample", "시험회사", "https://jobs.lever.co/sample/", objectMapper),
                        new GreenhouseCollector("sample", "시험회사", COUPANG, objectMapper)),
                new CrawlProperties("", "team@jobs.example", enabled, blocked, List.of()),
                site,
                new RequestThrottle(() -> 0L, duration -> {}),
                redis,
                Clock.system(ZoneId.of("Asia/Seoul")),
                new CrawlMetrics(meters));
    }

    private RequirementOrganizer organizer(boolean real) {
        return organizers.organizer(aiClient, real, reader(List.of()));
    }

    private Long lever() {
        return fixture.crawled("https://jobs.lever.co/sample/" + leverId);
    }

    private Long greenhouse() {
        return fixture.crawled(COUPANG + number);
    }

    private void leverAnswers(String description) {
        site.put(
                LEVER_API + leverId,
                200,
                "application/json",
                null,
                objectMapper.writeValueAsString(Map.of(
                        "id",
                        leverId,
                        "descriptionPlain",
                        description,
                        "lists",
                        List.of(Map.of("text", "자격 요건", "content", "<li>엑셀 사용</li><li>꼼꼼함</li>")),
                        "additionalPlain",
                        "")));
    }

    private void greenhouseAnswers(String content) {
        site.put(
                GREENHOUSE_API + number,
                200,
                "application/json",
                null,
                objectMapper.writeValueAsString(Map.of("id", Long.parseLong(number), "content", content)));
    }

    private String sent() {
        return aiClient.prompts().getFirst().content();
    }

    private double reads(String collector, String result) {
        return meters.counter("requirement.body.read", "collector", collector, "result", result)
                .count();
    }

    @Test
    @DisplayName("레버 공고 한 건을 읽어 요건만 저장하고 원문은 남기지 않는다")
    void leverPostingIsReadAndOrganized(CapturedOutput output) {
        Long postingId = lever();
        leverAnswers(MARK + " 총무를 찾습니다");
        aiClient.reply(GOOD);

        assertThat(organizer(true).organize(postingId)).isEqualTo(Outcome.DONE);

        assertThat(sent()).contains(MARK, "\n자격 요건\n- 엑셀 사용\n- 꼼꼼함");
        assertThat(fixture.requirements(postingId)).containsExactly("REQUIRED|총무 업무 경험|-|-|-|-|-");
        assertThat(output.getAll()).doesNotContain(MARK);
        assertThat(jdbcTemplate.queryForObject(
                        "select description from job_postings where id = ?", String.class, postingId))
                .isNull();
        // 정리기와 읽기가 남기는 키는 모두 글자 값이다. 키 이름과 값을 함께 본다.
        assertThat(redis.keys("requirement:*"))
                .isNotEmpty()
                .allSatisfy(key ->
                        assertThat(key + "=" + redis.opsForValue().get(key)).doesNotContain(MARK));
        assertThat(meters.getMeters())
                .isNotEmpty()
                .allSatisfy(meter -> assertThat(meter.getId().toString()).doesNotContain(MARK));
        assertThat(reads("lever-sample", "success")).isEqualTo(1);
    }

    @Test
    @DisplayName("그린하우스는 링크의 번호로 읽고, 이스케이프된 HTML 의 문단과 항목을 줄로 나눈다")
    void greenhouseContentKeepsLines() {
        Long postingId = greenhouse();
        greenhouseAnswers("&lt;h4&gt;자격&lt;/h4&gt;&lt;ul&gt;&lt;li&gt;&lt;p&gt;엑셀&amp;nbsp;사용&lt;/p&gt;&lt;/li&gt;"
                + "&lt;li&gt;&lt;strong&gt;꼼꼼&lt;/strong&gt;함&lt;br&gt;&lt;/li&gt;&lt;/ul&gt;"
                + "&lt;p&gt;문의: 김담당&lt;/p&gt;&lt;p&gt;급여 협의&lt;/p&gt;");
        aiClient.reply(GOOD);

        assertThat(organizer(true).organize(postingId)).isEqualTo(Outcome.DONE);

        assertThat(sent()).contains("자격\n- 엑셀 사용\n- 꼼꼼함\n", "급여 협의").doesNotContain("김담당", "<", "&");
        assertThat(site.requested).contains(GREENHOUSE_API + number).noneMatch(url -> url.contains("coupang"));
    }

    @Test
    @DisplayName("영어 공고의 담당자 이름 줄과 이메일, 전화번호는 빼고 보낸다")
    void englishRecruiterLineIsRemoved() {
        Long postingId = greenhouse();
        greenhouseAnswers("<p>Office manager wanted</p><p>Recruiter: Jane Doe</p>"
                + "<p>Hiring Manager : John Roe</p><p>Contact：Mary Major, +82 10-1234-5678</p>"
                + "<p>Send to jane@sample.example</p><p>Excel required</p>");
        aiClient.reply(GOOD);

        organizer(true).organize(postingId);

        assertThat(sent())
                .contains("Office manager wanted", "Excel required")
                .doesNotContain("Jane", "John", "Mary", "1234", "@");
    }

    @Test
    @DisplayName("그린하우스에서 담당자 표지 다음 줄의 이름은 보내지 않는다")
    void greenhouseNameOnTheNextLineIsNotSent() {
        Long postingId = greenhouse();
        greenhouseAnswers("<p>Recruiter:<br>Jane Doe</p><p>Excel required</p>");
        aiClient.reply(GOOD);

        organizer(true).organize(postingId);

        assertThat(sent()).contains("Excel required").doesNotContain("Jane", "Doe");
    }

    @Test
    @DisplayName("성을 앞에 적거나 꺾쇠에 메일을 붙인 다음 줄의 이름도 보내지 않는다")
    void nameInAnyShapeOnTheNextLineIsNotSent() {
        Long postingId = greenhouse();
        greenhouseAnswers("&lt;p&gt;Recruiter:&lt;br&gt;Doe, Jane&lt;/p&gt;"
                + "&lt;p&gt;Hiring Manager:&lt;br&gt;John Roe &amp;lt;john@sample.example&amp;gt;&lt;/p&gt;"
                + "&lt;p&gt;Excel required&lt;/p&gt;");
        aiClient.reply(GOOD);

        organizer(true).organize(postingId);

        assertThat(sent()).contains("Excel required").doesNotContain("Doe", "Jane", "John", "Roe", "@");
    }

    @Test
    @DisplayName("한글 담당자 표지 다음 줄의 영어 이름도 보내지 않는다")
    void englishNameAfterAKoreanLabelIsNotSent() {
        Long postingId = greenhouse();
        greenhouseAnswers("&lt;p&gt;담당자:&lt;br&gt;Jane Doe&lt;/p&gt;&lt;p&gt;Excel required&lt;/p&gt;");
        aiClient.reply(GOOD);

        organizer(true).organize(postingId);

        assertThat(sent()).contains("Excel required").doesNotContain("Jane", "Doe");
    }

    @Test
    @DisplayName("레버에서 담당자 제목의 목록에 적힌 이름은 보내지 않는다")
    void leverNameUnderAContactHeadingIsNotSent() {
        Long postingId = lever();
        site.put(
                LEVER_API + leverId,
                200,
                "application/json",
                null,
                objectMapper.writeValueAsString(Map.of(
                        "id",
                        leverId,
                        "descriptionPlain",
                        "Office manager wanted",
                        "lists",
                        List.of(
                                Map.of("text", "Hiring Manager:", "content", "<li>Jane Doe</li>"),
                                Map.of("text", "Requirements", "content", "<li>Excel required</li>")))));
        aiClient.reply(GOOD);

        organizer(true).organize(postingId);

        assertThat(sent()).contains("Excel required").doesNotContain("Jane", "Doe");
    }

    @Test
    @DisplayName("스위치를 켜야 회사 공고를 보낸다")
    void companyPostingsFollowTheSwitch() {
        Long postingId = lever();
        leverAnswers("총무를 찾습니다");

        assertThat(organizer(false).organize(postingId)).isEqualTo(Outcome.SKIPPED);

        assertThat(site.requested).isEmpty();
        assertThat(aiClient.prompts()).isEmpty();
    }

    @Test
    @DisplayName("막은 회사의 공고는 읽지 않는다")
    void blockedCompanyIsNotRead() {
        Long postingId = lever();

        assertThat(organizers.organizer(aiClient, true, reader(List.of("시험회사"))).organize(postingId))
                .isEqualTo(Outcome.SKIPPED);

        assertThat(site.requested).isEmpty();
    }

    @Test
    @DisplayName("robots.txt 가 거절하면 그 수집기를 하루 쉰다")
    void robotsRefusalPausesCollector() {
        site.put("https://api.lever.co/robots.txt", 200, "text/plain", null, "User-agent: *\nDisallow: /\n");
        Long first = lever();
        Long second = fixture.crawled("https://jobs.lever.co/sample/" + UUID.randomUUID());

        organizer(true).organize(first);
        organizer(true).organize(second);

        assertThat(site.requested).containsExactly("https://api.lever.co/robots.txt");
        assertThat(redis.getExpire("requirement:blocked:lever-sample")).isPositive();
        assertThat(fixture.status(second)).isEqualTo("PENDING");
    }

    @Test
    @DisplayName("쉬는 수집기의 공고는 후보에서 뺀다")
    void pausedCollectorIsNotTargeted() {
        Long paused = lever();
        Long readable = greenhouse();
        redis.opsForValue().set("requirement:blocked:lever-sample", "1", java.time.Duration.ofHours(1));

        assertThat(organizer(true).targets().ids()).contains(readable).doesNotContain(paused);
    }

    @Test
    @DisplayName("글이 그림뿐인 공고는 FAILED 로 두고 다시 읽지 않는다")
    void emptyBodyIsFailed() {
        Long postingId = greenhouse();
        greenhouseAnswers("&lt;p&gt;&lt;img src=\"https://sample.example/a.png\"&gt;&lt;/p&gt;");

        organizer(true).organize(postingId);
        organizer(true).organize(postingId);

        assertThat(fixture.status(postingId)).isEqualTo("FAILED");
        assertThat(site.requested.stream().filter((GREENHOUSE_API + number)::equals))
                .hasSize(1);
        assertThat(aiClient.prompts()).isEmpty();
        assertThat(reads("greenhouse-sample", "empty")).isEqualTo(1);
    }

    @Test
    @DisplayName("세 번 읽지 못하면 FAILED 가 되고, 실패 기록이 지워진 뒤 읽히면 DONE 이 된다")
    void thirdReadFailureIsFailedAndRecovers() {
        Long postingId = lever();

        organizer(true).organize(postingId);
        organizer(true).organize(postingId);
        assertThat(fixture.status(postingId)).isEqualTo("PENDING");
        organizer(true).organize(postingId);
        assertThat(fixture.status(postingId)).isEqualTo("FAILED");
        assertThat(reads("lever-sample", "failed")).isEqualTo(3);

        forget();
        leverAnswers("총무를 찾습니다");
        aiClient.reply(GOOD);

        assertThat(organizer(true).organize(postingId)).isEqualTo(Outcome.DONE);
        assertThat(fixture.status(postingId)).isEqualTo("DONE");
    }

    @Test
    @DisplayName("다른 공고의 답이 오면 읽지 못한 것으로 본다")
    void otherPostingAnswerIsRefused() {
        Long postingId = greenhouse();
        site.put(GREENHOUSE_API + number, 200, "application/json", null, "{\"id\": 1, \"content\": \"다른 공고\"}");

        organizer(true).organize(postingId);

        assertThat(aiClient.prompts()).isEmpty();
        assertThat(reads("greenhouse-sample", "failed")).isEqualTo(1);
    }

    @Test
    @DisplayName("원문 읽는 법이 없는 수집기의 공고는 고르지 않는다")
    void collectorWithoutBodyIsNotTargeted() {
        Long unreadable = fixture.crawled("https://jobs.example/careers/" + number);
        Long readable = lever();
        PostingBodyReader reader = new PostingBodyReader(
                List.of(
                        new FakeSiteCollector(),
                        new LeverCollector("sample", "시험회사", "https://jobs.lever.co/sample/", objectMapper)),
                new CrawlProperties(
                        "",
                        "team@jobs.example",
                        Map.of("fake-site", new CrawlProperties.Collector(true)),
                        List.of(),
                        List.of()),
                site,
                new RequestThrottle(() -> 0L, duration -> {}),
                redis,
                Clock.system(ZoneId.of("Asia/Seoul")),
                new CrawlMetrics(meters));

        assertThat(organizers.organizer(aiClient, true, reader).targets().ids())
                .contains(readable)
                .doesNotContain(unreadable);
    }

    @Test
    @DisplayName("회사 하나의 원문은 하루 200번까지만 읽는다")
    void companyReadsStopAtDailyLimit() {
        Long postingId = lever();
        PostingBodyReader reader = reader(List.of());
        redis.opsForValue()
                .set("requirement:body-reads:lever-sample:" + java.time.LocalDate.now(ZoneId.of("Asia/Seoul")), "200");

        assertThat(organizers.organizer(aiClient, true, reader).organize(postingId))
                .isEqualTo(Outcome.EXHAUSTED);

        assertThat(site.requested).isEmpty();
        assertThat(fixture.status(postingId)).isEqualTo("PENDING");
    }

    @Test
    @DisplayName("원문 읽기 숫자는 읽기 전에 0 으로 만들어 첫 건이 상황판에서 빠지지 않는다")
    void bodyReadCountersStartAtZero() {
        new CrawlMetrics(meters).prepare("lever-sample");

        assertThat(meters.find("requirement.body.read")
                        .tag("collector", "lever-sample")
                        .counters())
                .extracting(counter -> counter.getId().getTag("result") + "=" + counter.count())
                .containsExactlyInAnyOrder("success=0.0", "empty=0.0", "failed=0.0");
    }
}
