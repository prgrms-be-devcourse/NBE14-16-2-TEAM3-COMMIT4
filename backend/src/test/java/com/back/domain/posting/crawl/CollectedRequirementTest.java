package com.back.domain.posting.crawl;

import static org.assertj.core.api.Assertions.assertThat;

import com.back.domain.ai.client.AiFailure;
import com.back.domain.posting.requirement.RequirementOrganizer;
import com.back.domain.posting.requirement.RequirementOrganizer.Outcome;
import com.back.support.IntegrationTest;
import com.back.support.RequirementFixture;
import com.back.support.RequirementOrganizers;
import com.back.support.ScriptedAiClient;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import jakarta.persistence.EntityManager;
import java.net.URI;
import java.time.Clock;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.logging.LogLevel;
import org.springframework.boot.logging.LoggingSystem;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.context.annotation.Import;
import org.springframework.data.redis.connection.DataType;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionTemplate;

/** 수집한 공고의 원문을 다시 읽어 정리한다. 원문은 DB, Redis, 로그 어디에도 남으면 안 된다. */
@IntegrationTest
@Import(RequirementOrganizers.class)
@ExtendWith(OutputCaptureExtension.class)
class CollectedRequirementTest {

    /** 지어낸 원문에 심는 표식. */
    private static final String MARK = "원문표식문장";

    private static final String BODY = MARK + " 우리 팀은 분기마다 비품과 계약을 챙길 총무 담당자를 찾고 있으며 꼼꼼한 분이면 좋겠습니다 " + MARK;
    private static final String GOOD = "{\"requirements\": [{\"kind\": \"REQUIRED\", \"content\": \"총무 업무 경험\"}]}";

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

    @Autowired
    private LoggingSystem loggingSystem;

    private final FakeSite site = new FakeSite();
    private final ScriptedAiClient aiClient = new ScriptedAiClient();
    private final String path = "/careers/" + UUID.randomUUID();
    private final String url = "https://jobs.example" + path;
    private RequirementFixture fixture;
    private Long postingId;

    /** 본문까지 읽는 본보기 수집기. */
    private static class BodyCollector extends FakeSiteCollector {

        private boolean broken;
        private boolean nothing;
        private boolean officialApi;
        private boolean notReady;
        private boolean mayBeEmpty;
        private int dailyReads = Integer.MAX_VALUE;

        @Override
        public boolean ready() {
            return !notReady;
        }

        @Override
        public boolean bodyMayBeEmpty() {
            return mayBeEmpty;
        }

        @Override
        public boolean readsBody() {
            return true;
        }

        @Override
        public int dailyBodyReads() {
            return dailyReads;
        }

        @Override
        public Set<String> apiHosts() {
            return officialApi ? hosts() : Set.of();
        }

        @Override
        public Optional<String> readBody(CrawlSession session, String url) {
            String text =
                    session.get(URI.create(url)).html().select(".description").text();
            if (broken) {
                throw new IllegalStateException("읽다가 깨짐: " + text);
            }
            return nothing ? Optional.empty() : Optional.of(text);
        }
    }

    private final BodyCollector collector = new BodyCollector();

    @BeforeEach
    void setUp() {
        loggingSystem.setLogLevel(LoggingSystem.ROOT_LOGGER_NAME, LogLevel.DEBUG);
        fixture = new RequirementFixture(entityManager, transaction, jdbcTemplate);
        postingId = fixture.crawled(url);
        site.html(url, "<div class='description'>" + BODY + "</div>");
        forgetPauses();
    }

    @AfterEach
    void cleanUp() {
        loggingSystem.setLogLevel(LoggingSystem.ROOT_LOGGER_NAME, LogLevel.INFO);
        fixture.cleanUp();
        forgetPauses();
    }

    private void forgetPauses() {
        redis.delete(redis.keys("requirement:*"));
    }

    private RequirementOrganizer organizer(boolean enabled, String contact, List<String> blocked) {
        CrawlProperties properties = new CrawlProperties(
                "", contact, Map.of("fake-site", new CrawlProperties.Collector(enabled)), blocked, List.of());
        return organizers.organizer(
                aiClient,
                false,
                new PostingBodyReader(
                        List.of(collector),
                        properties,
                        site,
                        new RequestThrottle(() -> 0L, duration -> {}),
                        redis,
                        Clock.system(ZoneId.of("Asia/Seoul")),
                        new CrawlMetrics(new SimpleMeterRegistry())));
    }

    private Outcome organize() {
        return organizer(true, "team@jobs.example", List.of()).organize(postingId);
    }

    @Test
    @DisplayName("원문을 다시 읽어 요건만 저장하고 원문은 어디에도 남기지 않는다")
    void organizesWithoutKeepingBody(CapturedOutput output) {
        aiClient.reply(GOOD);

        assertThat(organize()).isEqualTo(Outcome.DONE);

        assertThat(fixture.requirements(postingId)).containsExactly("REQUIRED|총무 업무 경험|-|-|-|-|-");
        assertThat(aiClient.prompts())
                .singleElement()
                .satisfies(prompt -> assertThat(prompt.content()).contains(MARK));
        assertNoBodyLeft(output);
    }

    @ParameterizedTest
    @ValueSource(strings = {"AI", "SHAPE", "COPY", "CONTACT", "PHONE", "SAVE"})
    @DisplayName("AI 쪽에서 실패해도 원문이 남지 않는다")
    void aiFailuresKeepNothing(String kind, CapturedOutput output) {
        switch (kind) {
            case "AI" -> aiClient.fail(AiFailure.PROVIDER_ERROR);
            case "SHAPE" -> aiClient.reply("{\"requirements\": \"" + BODY + "\"}");
            case "COPY" -> aiClient.reply(requirement(BODY.substring(MARK.length(), MARK.length() + 45)));
            case "CONTACT" -> aiClient.reply(requirement("문의는 hr@jobs.example 로"));
            case "PHONE" -> aiClient.reply(requirement("문의는 +82 10 1234 5678"));
            default ->
                aiClient.reply(
                        "{\"requirements\": [{\"kind\": \"REQUIRED\", \"content\": \"" + MARK + "\", \"skills\": 1}]}");
        }

        // AI 쪽 실패는 회차를 멈춘다.
        assertThat(organize()).isEqualTo(kind.equals("AI") ? Outcome.STOP : Outcome.FAILED);

        assertThat(fixture.status(postingId)).isEqualTo("FAILED");
        assertThat(fixture.requirements(postingId)).isEmpty();
        assertNoBodyLeft(output);
    }

    private static String requirement(String content) {
        return "{\"requirements\": [{\"kind\": \"REQUIRED\", \"content\": \"" + content + "\"}]}";
    }

    @Test
    @DisplayName("원문을 읽다 깨지면 호출 없이 그대로 두고, 세 번이면 하루를 쉰다")
    void readFailuresBackOff(CapturedOutput output) {
        collector.broken = true;

        for (int i = 0; i < 5; i++) {
            assertThat(organize()).isEqualTo(Outcome.SKIPPED);
        }

        assertThat(site.requested.stream().filter(url::equals)).hasSize(3);
        assertThat(fixture.status(postingId)).isEqualTo("FAILED");
        assertThat(fixture.calls(postingId)).isEmpty();
        assertThat(aiClient.prompts()).isEmpty();
        assertNoBodyLeft(output);
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    @DisplayName("원문이 비어 있어도 읽기 실패로 세어, 세 번 뒤에는 요청하지 않는다")
    void emptyBodyBacksOff(boolean nothing) {
        collector.nothing = nothing;
        if (!nothing) {
            site.html(url, "<div class='description'> </div>");
        }

        for (int i = 0; i < 5; i++) {
            assertThat(organize()).isEqualTo(Outcome.SKIPPED);
        }

        assertThat(site.requested.stream().filter(url::equals)).hasSize(3);
        assertThat(aiClient.prompts()).isEmpty();
    }

    @Test
    @DisplayName("하루에 읽는 횟수를 다 쓰면 다른 공고도 더 요청하지 않는다")
    void dailyReadLimit() {
        collector.dailyReads = 2;
        collector.nothing = true;
        Long second = fixture.crawled(url + "-2");
        Long third = fixture.crawled(url + "-3");
        RequirementOrganizer organizer = organizer(true, "team@jobs.example", List.of());

        assertThat(organizer.targets().ids()).contains(postingId, second, third);
        assertThat(organizer.organize(postingId)).isEqualTo(Outcome.SKIPPED);
        // 마지막 호출을 쓴 뒤부터는 그 수집기의 공고를 고르지 않는다.
        for (Long id : List.of(second, third, postingId)) {
            assertThat(organizer.organize(id)).isEqualTo(Outcome.EXHAUSTED);
        }
        Long other = fixture.crawled("https://example.com/jobs/other-" + second);
        assertThat(organizer.targets().ids()).contains(other).doesNotContain(postingId, second, third);

        assertThat(site.requested.stream().filter(requested -> requested.startsWith(url)))
                .containsExactly(url, url + "-2");
    }

    @Test
    @DisplayName("자격 글이 비어 있으면 AI 를 부르지 않고 요건도 만들지 않으며 다시 읽지 않는다")
    void emptyTextsAreNotAskedOrReadAgain() {
        collector.mayBeEmpty = true;
        site.html(url, "<div class='description'> </div>");

        for (int i = 0; i < 3; i++) {
            assertThat(organize()).isEqualTo(Outcome.SKIPPED);
        }

        assertThat(site.requested.stream().filter(url::equals)).hasSize(1);
        assertThat(aiClient.prompts()).isEmpty();
        assertThat(fixture.requirements(postingId)).isEmpty();
        assertThat(fixture.status(postingId)).isEqualTo("FAILED");
    }

    @Test
    @DisplayName("키가 없어 준비되지 않은 수집기의 원문은 요청하지 않는다")
    void notReadyCollector() {
        collector.notReady = true;

        assertThat(organize()).isEqualTo(Outcome.SKIPPED);

        assertThat(site.requested).isEmpty();
    }

    @Test
    @DisplayName("공식 API 로 적은 호스트의 원문은 수집할 때처럼 robots.txt 를 보지 않고 읽는다")
    void officialApiSkipsRobots() {
        collector.officialApi = true;
        site.robots("User-agent: *\nDisallow: /careers/\n");
        aiClient.reply(GOOD);

        assertThat(organize()).isEqualTo(Outcome.DONE);

        assertThat(site.requested).containsExactly(url);
    }

    @ParameterizedTest
    @ValueSource(ints = {403, 429})
    @DisplayName("사이트가 막으면 그 수집기를 하루 쉰다")
    void blockedSite(int status) {
        site.status(url, status);

        organize();
        organize();

        assertThat(site.requested.stream().filter(url::equals)).hasSize(1);
        assertThat(redis.getExpire("requirement:blocked:fake-site")).isPositive();
    }

    @Test
    @DisplayName("꺼진 수집기, 연락처 없음, 차단한 회사는 요청하지 않는다")
    void notRead() {
        assertThat(organizer(false, "team@jobs.example", List.of()).organize(postingId))
                .isEqualTo(Outcome.SKIPPED);
        assertThat(organizer(true, " ", List.of()).organize(postingId)).isEqualTo(Outcome.SKIPPED);
        assertThat(organizer(true, "team@jobs.example", List.of("시험회사")).organize(postingId))
                .isEqualTo(Outcome.SKIPPED);

        assertThat(site.requested).isEmpty();
        assertThat(aiClient.prompts()).isEmpty();
    }

    private void assertNoBodyLeft(CapturedOutput output) {
        // DEBUG 까지 모였는지 먼저 본다.
        assertThat(output.getAll()).contains(" DEBUG ").doesNotContain(MARK);
        List<String> columns = jdbcTemplate.queryForList(
                "select concat(table_name, '.', column_name) from information_schema.columns"
                        + " where table_schema = database() and data_type like '%char%' or table_schema = database()"
                        + " and data_type like '%text%'",
                String.class);
        assertThat(columns).contains("job_postings.description", "posting_requirements.content");
        for (String column : columns) {
            String[] name = column.split("\\.", 2);
            assertThat(jdbcTemplate.queryForObject(
                            "select count(*) from `" + name[0] + "` where `" + name[1] + "` like ?",
                            Integer.class,
                            "%" + MARK + "%"))
                    .as(column)
                    .isZero();
        }
        assertThat(redisDump()).doesNotContain(MARK);
    }

    private String redisDump() {
        List<Object> dump = new ArrayList<>();
        for (String key : Objects.requireNonNull(redis.keys("*"))) {
            dump.add(key);
            DataType type = redis.type(key);
            switch (type) {
                case STRING -> dump.add(redis.opsForValue().get(key));
                case HASH -> dump.add(redis.opsForHash().entries(key));
                case SET -> dump.add(redis.opsForSet().members(key));
                case ZSET -> dump.add(redis.opsForZSet().range(key, 0, -1));
                case LIST -> dump.add(redis.opsForList().range(key, 0, -1));
                default -> throw new AssertionError("모르는 종류: " + type);
            }
        }
        return dump.toString();
    }
}
