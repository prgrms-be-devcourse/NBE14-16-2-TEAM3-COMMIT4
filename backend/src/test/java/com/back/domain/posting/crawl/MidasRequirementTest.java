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
import java.time.Duration;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.context.annotation.Import;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.ObjectMapper;

/** 마이다스 채용 화면을 쓰는 회사의 공고 원문을 공고 한 건 API 로 읽어 정리한다. 응답은 지어낸 것이다. */
@IntegrationTest
@Import(RequirementOrganizers.class)
@ExtendWith(OutputCaptureExtension.class)
class MidasRequirementTest {

    private static final String MARK = "원문표식문장";
    private static final String GOOD = "{\"requirements\": [{\"kind\": \"REQUIRED\", \"content\": \"총무 업무 경험\"}]}";
    private static final String API = "https://api-recruiter.recruiter.co.kr";
    private static final String DETAIL = API + "/position/v2/jobflex/";
    private static final String COMPANY = "madeupco";
    private static final String PREFIX = COMPANY + ".recruiter.co.kr";
    private static final String LINK = "https://" + PREFIX + "/career/jobs/";
    // 요건을 정리할 만큼 긴 지어낸 글
    private static final String DUTIES = "<p>지어낸 총무팀에서 함께 일할 분을 찾습니다. 비품을 관리하고 행사를 준비하며 문서를 정리합니다.</p>"
            + "<ul><li>엑셀을 다룰 수 있는 분</li><li>꼼꼼하게 기록하는 분</li></ul>";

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
    private final ObjectMapper objectMapper = new ObjectMapper();
    private final List<Duration> sleeps = new ArrayList<>();
    private final long number = System.nanoTime();
    private RequirementFixture fixture;

    @BeforeEach
    void setUp() {
        fixture = new RequirementFixture(entityManager, transaction, jdbcTemplate);
        robots("User-agent: *\nAllow: /position/\nDisallow: /\n");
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

    private void robots(String rules) {
        site.put(API + "/robots.txt", 200, "text/plain", null, rules);
    }

    private PostingBodyReader reader(boolean enabled, List<String> blocked) {
        return new PostingBodyReader(
                List.of(new MidasCollector(COMPANY, "시험회사", objectMapper)),
                new CrawlProperties(
                        "",
                        "team@jobs.example",
                        Map.of("midas-" + COMPANY, new CrawlProperties.Collector(enabled)),
                        blocked,
                        List.of()),
                site,
                new RequestThrottle(() -> 0L, sleeps::add),
                redis,
                Clock.system(ZoneId.of("Asia/Seoul")),
                new CrawlMetrics(new SimpleMeterRegistry()));
    }

    private RequirementOrganizer organizer() {
        return organizers.organizer(aiClient, true, reader(true, List.of()));
    }

    private Long posting(long n) {
        return fixture.crawled(LINK + n);
    }

    private static Map<String, Object> detail(String html) {
        Map<String, Object> detail = new LinkedHashMap<>();
        detail.put("title", "지어낸 직무");
        detail.put("jobDescription", html);
        detail.put("jobDescriptionType", "HTML");
        detail.put("submissionStatus", "IN_SUBMISSION");
        return detail;
    }

    private void answers(long n, String response) {
        site.put(DETAIL + n + " " + PREFIX, 200, "application/json", null, response);
    }

    private void answers(long n, Map<String, Object> detail) {
        answers(n, objectMapper.writeValueAsString(detail));
    }

    private String sent() {
        return aiClient.prompts().getFirst().content();
    }

    @Test
    @DisplayName("켠 회사의 공고는 상세 한 건을 3초 간격으로 읽어 요건만 저장하고 원문은 남기지 않는다")
    void readsAndOrganizes(CapturedOutput output) {
        Long postingId = posting(number);
        answers(number, detail("<p>" + MARK + "</p>" + DUTIES));
        aiClient.reply(GOOD);

        assertThat(organizer().organize(postingId)).isEqualTo(Outcome.DONE);

        assertThat(sent()).contains(MARK, "\n- 엑셀을 다룰 수 있는 분\n- 꼼꼼하게 기록하는 분");
        assertThat(site.requested).containsExactly(API + "/robots.txt", DETAIL + number);
        assertThat(sleeps).containsExactly(Duration.ofSeconds(3));
        assertThat(fixture.requirements(postingId)).containsExactly("REQUIRED|총무 업무 경험|-|-|-|-|-");
        assertThat(jdbcTemplate.queryForObject(
                        "select description from job_postings where id = ?", String.class, postingId))
                .isNull();
        assertThat(output.getAll()).doesNotContain(MARK);
        assertThat(redis.keys("requirement:*"))
                .isNotEmpty()
                .allSatisfy(key ->
                        assertThat(key + "=" + redis.opsForValue().get(key)).doesNotContain(MARK));
    }

    @Test
    @DisplayName("공고 글 칸만 읽고, 글 안의 담당자 이름과 연락처는 AI 에 보내지 않는다")
    void sendsNoContacts() {
        Long postingId = posting(number);
        Map<String, Object> detail = detail(DUTIES + "<p>담당자 : 홍길동 과장</p><p>문의: 02-123-4567, hong@madeup.example</p>");
        detail.put("managerName", "김아무개");
        detail.put("managerEmail", "kim@madeup.example");
        answers(number, detail);
        aiClient.reply(GOOD);

        assertThat(organizer().organize(postingId)).isEqualTo(Outcome.DONE);

        assertThat(sent()).contains("엑셀을 다룰 수 있는 분").doesNotContain("홍길동", "123-4567", "@", "김아무개");
    }

    @ParameterizedTest
    @DisplayName("글이 없거나 거의 없는 공고는 AI 를 부르지 않고, 다음 공고는 정리한다")
    @ValueSource(
            strings = {
                "",
                "<p><img src=\"https://madeup.example/a.png\"></p>",
                "<p><img src=\"https://madeup.example/a.png\"></p><p>자세한 내용은 위 그림 참조</p>",
                // 연락처를 지우면 남는 글이 거의 없다.
                "<p>문의: 채용 관련 궁금한 점은 아무 때나 편하게 지어낸 총무팀 담당자에게 전화 주시면 친절하게 알려 드립니다 02-123-4567</p>"
                        + "<p>자세한 내용은 위 그림 참조</p>"
            })
    void skipsAlmostEmptyText(String html) {
        Long empty = posting(number);
        Long next = posting(number + 1);
        answers(number, detail(html));
        answers(number + 1, detail(DUTIES));
        aiClient.reply(GOOD);

        assertThat(organizer().organize(empty)).isEqualTo(Outcome.SKIPPED);
        assertThat(aiClient.prompts()).isEmpty();
        assertThat(fixture.status(empty)).isEqualTo("FAILED");
        assertThat(organizer().organize(next)).isEqualTo(Outcome.DONE);
    }

    @ParameterizedTest
    @DisplayName("내려갔거나 모양이 다른 답이면 AI 를 부르지 않고 글을 로그에 남기지 않으며, 다음 공고는 정리한다")
    @ValueSource(
            strings = {
                // 접수중이었다면 정리했을 만큼 긴 글
                "{\"jobDescription\": \"" + MARK + DUTIES + "\"," + " \"submissionStatus\": \"POST_SUBMISSION\"}",
                "{\"title\": \"" + MARK + "\", \"submissionStatus\": \"IN_SUBMISSION\"}",
                "{\"jobDescription\": {\"text\": \"" + MARK + "\"}, \"submissionStatus\": \"IN_SUBMISSION\"}",
                "<html>" + MARK + "</html>"
            })
    void refusesOtherAnswers(String response, CapturedOutput output) {
        Long gone = posting(number);
        Long next = posting(number + 1);
        answers(number, response);
        answers(number + 1, detail(DUTIES));
        aiClient.reply(GOOD);

        assertThat(organizer().organize(gone)).isEqualTo(Outcome.SKIPPED);
        assertThat(aiClient.prompts()).isEmpty();
        // 빈 글이 아니라 읽지 못한 것이어서 다시 해 본다.
        assertThat(fixture.status(gone)).isEqualTo("PENDING");
        assertThat(organizer().organize(next)).isEqualTo(Outcome.DONE);
        assertThat(output.getAll()).doesNotContain(MARK);
    }

    @Test
    @DisplayName("없어진 공고(404)는 AI 를 부르지 않고, 다음 공고는 정리한다")
    void skipsMissingPosting() {
        Long missing = posting(number);
        Long next = posting(number + 1);
        answers(number + 1, detail(DUTIES));
        aiClient.reply(GOOD);

        assertThat(organizer().organize(missing)).isEqualTo(Outcome.SKIPPED);
        assertThat(aiClient.prompts()).isEmpty();
        assertThat(organizer().organize(next)).isEqualTo(Outcome.DONE);
    }

    @Test
    @DisplayName("꺼진 회사와 막은 회사의 공고는 요청하지 않는다")
    void disabledOrBlockedCompanyIsNotRead() {
        Long postingId = posting(number);

        organizers.organizer(aiClient, true, reader(false, List.of())).organize(postingId);
        organizers.organizer(aiClient, true, reader(true, List.of("시험회사"))).organize(postingId);

        assertThat(site.requested).isEmpty();
        assertThat(aiClient.prompts()).isEmpty();
    }

    @Test
    @DisplayName("robots.txt 가 상세 주소를 막으면 상세를 요청하지 않는다")
    void keepsRobots() {
        robots("User-agent: *\nDisallow: /position/v2/\n");
        Long postingId = posting(number);

        organizer().organize(postingId);

        assertThat(site.requested).containsExactly(API + "/robots.txt");
        assertThat(aiClient.prompts()).isEmpty();
    }

    @Test
    @DisplayName("공고 번호가 아닌 주소는 요청하지 않는다")
    void requestsOnlyByNumber() {
        Long postingId = fixture.crawled(LINK + number + "/attachFile");

        organizer().organize(postingId);

        assertThat(site.requested).isEmpty();
        assertThat(aiClient.prompts()).isEmpty();
    }
}
