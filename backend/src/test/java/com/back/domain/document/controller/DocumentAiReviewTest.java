package com.back.domain.document.controller;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.back.domain.ai.client.AiClient;
import com.back.domain.ai.client.AiFailure;
import com.back.domain.ai.client.AiPrompt;
import com.back.domain.ai.client.AiReply;
import com.back.domain.document.repository.ReviewLockRepository;
import com.back.domain.document.repository.ReviewLockRepository.ReviewLock;
import com.back.domain.document.service.DocumentAiReviewService;
import com.back.domain.document.support.DocumentFixture;
import com.back.domain.document.support.TestFiles;
import com.back.global.security.LoginUser;
import com.back.support.IntegrationTest;
import com.back.support.ScriptedAiClient;
import com.jayway.jsonpath.JsonPath;
import com.zaxxer.hikari.HikariDataSource;
import java.nio.charset.StandardCharsets;
import java.time.LocalDateTime;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Function;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import javax.sql.DataSource;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.data.redis.RedisConnectionFailureException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.AbstractMockHttpServletRequestBuilder;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * AI 로 문서를 검토한다 (명세 3-3, 3-4, 3-11, 3-12, 3-13). 진짜 AI 대신 정해 둔 답을 주는 가짜를 쓴다.
 *
 * <p>뒤에서 도는 검토가 끝났는지는 잠금을 푸는 순간의 신호로 안다. 정해진 시간만큼 기다리지 않는다.
 */
@IntegrationTest
@AutoConfigureMockMvc
@Import(DocumentAiReviewTest.FakeAiConfig.class)
class DocumentAiReviewTest {

    private static final String EMPTY = answer("[]", "null", "null", "[]", "[]", "[]", "[]");

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private DataSource dataSource;

    @Autowired
    private StringRedisTemplate redis;

    @Autowired
    private TransactionTemplate transaction;

    @Autowired
    private FakeAi fakeAi;

    @Autowired
    private DocumentAiReviewService service;

    @MockitoSpyBean
    private ReviewLockRepository locks;

    private final Map<Long, Semaphore> released = new ConcurrentHashMap<>();
    private ScriptedAiClient ai;
    private DocumentFixture fixture;
    private Long userId;
    private Long documentId;
    private Long versionId;

    @BeforeEach
    void setUp(@Value("${app.storage.path}") String folder) throws Exception {
        ai = new ScriptedAiClient();
        fakeAi.current = ai;
        doAnswer(call -> {
                    Object result = call.callRealMethod();
                    releasedOf(call.<ReviewLock>getArgument(0).versionId()).release();
                    return result;
                })
                .when(locks)
                .release(any());
        fixture = new DocumentFixture(jdbc, folder);
        userId = fixture.createUser();
        jdbc.update("update users set ai_consent_at = now(6) where id = ?", userId);
        documentId = fixture.addDocument(userId, "RESUME", "이력서");
        versionId = fixture.addVersion(documentId, 1, null, "이력서 본문");
    }

    @AfterEach
    void tearDown() throws Exception {
        jdbc.update("delete from ai_call_logs where user_id = ?", userId);
        fixture.clean();
    }

    // ---------- 시작과 결과 ----------

    @Test
    @DisplayName("202 를 바로 주고, 끝날 때까지 PROCESSING 이다가 DONE 과 결과를 준다. 기다리는 동안 DB 연결을 쥐지 않는다")
    void review() throws Exception {
        setOtherBase();
        Gate gate = new Gate();
        AtomicInteger connections = new AtomicInteger(-1);
        ai.then(gate.holding(prompt -> {
            connections.set(
                    ((HikariDataSource) dataSource).getHikariPoolMXBean().getActiveConnections());
            return answer(
                    "[\"BACKEND\"]",
                    "2",
                    "\"BACHELOR\"",
                    "[{\"name\": \"Java\", \"score\": null}, {\"name\": \"토익\", \"score\": 900}]",
                    "[\"서울\"]",
                    "[\" 결제 API 개발 \"]",
                    "[\"협업\"]");
        }));

        String started = body(start(versionId).andExpect(status().isAccepted()));
        assertThat(JsonPath.<Map<String, Object>>read(started, "$.data"))
                .isEqualTo(Map.of("documentVersionId", versionId.intValue(), "status", "PROCESSING"));
        gate.awaitEntered(1);
        load(versionId)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.id").value((Object) null))
                .andExpect(jsonPath("$.data.documentVersionId").value(versionId))
                .andExpect(jsonPath("$.data.docType").value("RESUME"))
                .andExpect(jsonPath("$.data.method").value((Object) null))
                .andExpect(jsonPath("$.data.status").value("PROCESSING"))
                .andExpect(jsonPath("$.data.skills").isEmpty())
                .andExpect(jsonPath("$.data.isBase").value(false));
        detailReview(versionId, null, null, "PROCESSING");
        gate.open();
        awaitEnd(versionId);

        load(versionId)
                .andExpect(jsonPath("$.data.id").isNumber())
                .andExpect(jsonPath("$.data.method").value("AI"))
                .andExpect(jsonPath("$.data.status").value("DONE"))
                .andExpect(jsonPath("$.data.jobCategories[0].value").value("BACKEND"))
                .andExpect(jsonPath("$.data.jobCategories[0].origin").value("AI"))
                .andExpect(jsonPath("$.data.careerYears").value(2))
                .andExpect(jsonPath("$.data.education").value("BACHELOR"))
                .andExpect(jsonPath("$.data.regions[0].name").value("서울"))
                .andExpect(jsonPath("$.data.regions[0].origin").value("AI"))
                .andExpect(jsonPath("$.data.skills.length()").value(2))
                .andExpect(jsonPath("$.data.skills[?(@.name == 'TOEIC')].score").value(900))
                .andExpect(jsonPath("$.data.skills[?(@.name == 'Java')].origin").value("AI"))
                .andExpect(jsonPath("$.data.talentTags[0].name").value("협업"))
                .andExpect(jsonPath("$.data.experiences[0].content").value("결제 API 개발"))
                .andExpect(jsonPath("$.data.experiences[0].origin").value("AI"))
                .andExpect(jsonPath("$.data.aiResultVersion").value((Object) null));
        detailReview(versionId, reviewIdOf(versionId), "AI", "DONE");
        assertThat(connections).hasValue(0);
        assertThat(counted()).containsExactly(true);
        AiPrompt prompt = ai.prompts().getFirst();
        assertThat(prompt.content()).isEqualTo("이력서 본문");
        assertThat(prompt.instructions()).contains("BACKEND", "서울", "꼼꼼함").doesNotContain("%s");

        // 이미 AI 결과가 있으면 AI 를 다시 부르지 않는다
        assertThat(body(start(versionId).andExpect(status().isOk()))).isEqualTo(body(load(versionId)));
        assertThat(ai.prompts()).hasSize(1);
    }

    @Test
    @DisplayName("같은 버전을 두 번 누르면 409 와 시작 시각을 주고, 다른 버전은 동시에 검토한다")
    void together() throws Exception {
        Long v2 = fixture.addVersion(documentId, 2, null, "둘째 본문");
        Gate gate = new Gate();
        ai.then(gate.holding(prompt -> EMPTY)).then(gate.holding(prompt -> EMPTY));

        start(versionId).andExpect(status().isAccepted());
        gate.awaitEntered(1);
        String error = body(expectError(start(versionId), 409, "REVIEW_IN_PROGRESS")
                .andExpect(jsonPath("$.error.details.documentVersionId").value(versionId)));
        assertThat(JsonPath.<String>read(error, "$.error.details.startedAt")).endsWith("+09:00");
        start(v2).andExpect(status().isAccepted());
        gate.awaitEntered(1); // 첫 검토가 끝나지 않았는데 둘째도 AI 를 부르고 있다
        assertThat(ai.prompts()).hasSize(2);

        gate.open();
        awaitEnd(versionId);
        awaitEnd(v2);
        load(versionId).andExpect(jsonPath("$.data.status").value("DONE"));
        load(v2).andExpect(jsonPath("$.data.status").value("DONE"));
    }

    @Test
    @DisplayName("그 종류의 베이스가 없으면 횟수를 세지 않고, 있으면 센다")
    void firstBaseIsFree() throws Exception {
        ai.reply(EMPTY).reply(EMPTY);
        startAndWait(versionId);
        assertThat(counted()).containsExactly(false);

        setOtherBase();
        Long v2 = fixture.addVersion(documentId, 2, null, "본문");
        startAndWait(v2);
        assertThat(counted()).containsExactly(false, true);
    }

    @Test
    @DisplayName("목록에 없는 이름과 이상한 숫자는 그 칸만 비운다. 만점을 넘거나 읽지 못한 점수는 점수만 비우고 스킬은 남긴다")
    void messyAnswer() throws Exception {
        ai.reply(answer(
                "[\"BACKEND\", \"CHEF\", null, \"BACKEND\"]",
                "61",
                "\"KINDERGARTEN\"",
                """
                [{"name": "TOEIC", "score": 991}, {"name": "java", "score": 100}, {"name": "Java"},
                 {"name": "없는 기술 이름"}, {"name": null}, null]""",
                "[\"달나라\", \"서울\", null]",
                "[\"\", null, \"경험\", \"%s\"]".formatted("가".repeat(20_001)),
                "[\"성장\", \"용맹\"]"));
        startAndWait(versionId);

        String response =
                body(load(versionId).andExpect(jsonPath("$.data.status").value("DONE")));
        assertThat(JsonPath.<List<String>>read(response, "$.data.jobCategories[*].value"))
                .containsExactly("BACKEND");
        assertThat(JsonPath.<Integer>read(response, "$.data.careerYears")).isNull();
        assertThat(JsonPath.<String>read(response, "$.data.education")).isNull();
        assertThat(JsonPath.<List<String>>read(response, "$.data.skills[*].name"))
                .containsExactlyInAnyOrder("Java", "TOEIC");
        assertThat(JsonPath.<List<Integer>>read(response, "$.data.skills[*].score"))
                .containsExactly(null, null);
        assertThat(JsonPath.<List<String>>read(response, "$.data.regions[*].name"))
                .containsExactly("서울");
        assertThat(JsonPath.<List<String>>read(response, "$.data.experiences[*].content"))
                .containsExactly("경험");
        assertThat(JsonPath.<List<String>>read(response, "$.data.talentTags[*].name"))
                .containsExactly("성장");
    }

    @Test
    @DisplayName("시험 점수는 0 부터 만점까지의 정수만 저장하고, 같은 시험이 두 번 나오면 점수가 있는 쪽을 쓴다")
    void scores() throws Exception {
        Map<String, Integer> cases = new LinkedHashMap<>();
        cases.put("{\"name\": \"TOEIC\", \"score\": 0}", 0);
        cases.put("{\"name\": \"TOEIC\", \"score\": 990}", 990);
        cases.put("{\"name\": \"TOEIC\", \"score\": -1}", null);
        cases.put("{\"name\": \"TOEIC\", \"score\": 900.5}", null);
        cases.put("{\"name\": \"TOEIC\", \"score\": \"구백\"}", null);
        cases.put("{\"name\": \"TOEIC\", \"score\": 99999999999999}", null);
        cases.put("{\"name\": \"TOEIC\", \"score\": 2000}, {\"name\": \"토익\", \"score\": 850}", 850);
        int versionNo = 2;
        for (Map.Entry<String, Integer> each : cases.entrySet()) {
            Long version = fixture.addVersion(documentId, versionNo++, null, "본문");
            ai.reply(answer("[]", "null", "null", "[" + each.getKey() + "]", "[]", "[]", "[]"));
            startAndWait(version);
            assertThat(JsonPath.<List<Integer>>read(body(load(version)), "$.data.skills[*].score"))
                    .as(each.getKey())
                    .containsExactly(each.getValue());
        }
    }

    @Test
    @DisplayName("AI 가 스킬을 아주 많이 답해도 앞의 100개까지만 찾는다")
    void tooManySkills() throws Exception {
        String unknown = "{\"name\": \"없는 기술\"},";
        ai.reply(answer(
                "[]",
                "null",
                "null",
                "[" + unknown.repeat(99) + "{\"name\": \"Java\"}, {\"name\": \"Spring\"}]",
                "[]",
                "[]",
                "[]"));
        startAndWait(versionId);

        assertThat(JsonPath.<List<String>>read(body(load(versionId)), "$.data.skills[*].name"))
                .containsExactly("Java");
    }

    @Test
    @DisplayName("앞뒤 공백을 떼면 똑같은 경험은 하나만 남기고, 그다음 100개로 자른다")
    void sameExperiences() throws Exception {
        String different =
                IntStream.rangeClosed(1, 100).mapToObj(i -> "\"경험 " + i + "\"").collect(Collectors.joining(", "));
        ai.reply(answer("[]", "null", "null", "[]", "[]", "[\" 경험 1 \", \"경험 1\", " + different + "]", "[]"));
        startAndWait(versionId);

        assertThat(JsonPath.<List<String>>read(body(load(versionId)), "$.data.experiences[*].content"))
                .hasSize(100)
                .doesNotHaveDuplicates()
                .startsWith("경험 1", "경험 2")
                .endsWith("경험 100");
    }

    @Test
    @DisplayName("긴 문서는 앞 20만 자까지만 보낸다")
    void longText() throws Exception {
        Long longVersion = fixture.addVersion(documentId, 2, null, "가".repeat(200_000) + "뒤");
        ai.reply(EMPTY);

        startAndWait(longVersion);

        assertThat(ai.prompts().getFirst().content()).isEqualTo("가".repeat(200_000));
    }

    // ---------- 시작하지 못함 ----------

    @Test
    @DisplayName("남의 버전은 404, 기타 문서는 400, 글자를 뽑지 못했으면 409 이고 잠금을 남기지 않는다")
    void cannotStart() throws Exception {
        Long etc = fixture.addVersion(fixture.addDocument(userId, "ETC", "기타"), 1, null, "본문");
        Long failed = fixture.addVersion(documentId, 2, null, null);
        Long others = fixture.addVersion(fixture.addDocument(fixture.createUser(), "RESUME", "남"), 1, null, "본문");

        expectError(start(others), 404, "NOT_FOUND");
        expectError(start(etc), 400, "DOC_TYPE_NOT_REVIEWABLE");
        for (int i = 0; i < 2; i++) { // 잠금이 남았으면 둘째는 REVIEW_IN_PROGRESS 다
            String error = body(expectError(start(failed), 409, "TEXT_NOT_EXTRACTED"));
            assertThat(JsonPath.<String>read(error, "$.error.message")).contains("AI가 검토할 수 없어요");
        }
        assertThat(ai.prompts()).isEmpty();
    }

    @Test
    @DisplayName("오늘 3번을 다 썼고 그 종류의 베이스가 있으면 429 이고 잠금을 남기지 않는다")
    void limit() throws Exception {
        setOtherBase();
        useDailyLimit();
        for (int i = 0; i < 2; i++) {
            expectError(start(versionId), 429, "DAILY_LIMIT_EXCEEDED")
                    .andExpect(jsonPath("$.error.details.usageType").value("BASE_REVIEW"));
        }
        assertThat(ai.prompts()).isEmpty();
    }

    @Test
    @DisplayName("오늘 3번을 다 썼어도 그 종류의 베이스가 없으면 검토가 끝까지 되고 횟수를 세지 않는다. 다른 종류의 베이스는 상관없다")
    void firstBaseSkipsLimit() throws Exception {
        setOtherBase();
        useDailyLimit();
        Long portfolio = fixture.addVersion(fixture.addDocument(userId, "PORTFOLIO", "포트폴리오"), 1, null, "본문");
        ai.reply(EMPTY);

        startAndWait(portfolio);

        load(portfolio).andExpect(jsonPath("$.data.status").value("DONE"));
        assertThat(counted()).containsExactly(true, true, true, false);
    }

    @Test
    @DisplayName("시작한 뒤에 베이스가 생겨도 첫 베이스인지는 시작할 때 정한 대로다")
    void firstBaseIsDecidedOnce() throws Exception {
        useDailyLimit();
        ai.reply(EMPTY);

        // 회원 행을 잡고 있으면 미리 확인은 지나고, 부르기 직전의 확인에서 기다린다
        transaction.executeWithoutResult(status -> {
            jdbc.queryForObject("select id from users where id = ? for update", Long.class, userId);
            try {
                start(versionId).andExpect(status().isAccepted());
            } catch (Exception e) {
                throw new IllegalStateException(e);
            }
            setOtherBase();
        });
        awaitEnd(versionId);

        load(versionId).andExpect(jsonPath("$.data.status").value("DONE"));
        assertThat(counted()).containsExactly(true, true, true, false);
    }

    @Test
    @DisplayName("첫 베이스가 될 검토도 하루 전체 상한 20번에는 걸린다")
    void firstBaseKeepsTotalLimit() throws Exception {
        for (int i = 0; i < 20; i++) {
            addLog(null, "FAILED", false, "TIMEOUT");
        }
        expectError(start(versionId), 429, "DAILY_AI_CALL_LIMIT_EXCEEDED");
        assertThat(ai.prompts()).isEmpty();
    }

    @Test
    @DisplayName("동의하기 전에는 409 이고, API 로 동의하면 같은 검토가 202 를 받고 결과까지 저장된다")
    void consentThenReview() throws Exception {
        jdbc.update("update users set ai_consent_at = null where id = ?", userId);
        ai.reply(EMPTY);

        expectError(start(versionId), 409, "AI_CONSENT_REQUIRED");
        perform(post("/api/v1/users/me/ai-consent")).andExpect(status().isNoContent());
        startAndWait(versionId);

        load(versionId)
                .andExpect(jsonPath("$.data.status").value("DONE"))
                .andExpect(jsonPath("$.data.method").value("AI"));
    }

    // ---------- 이력서로 채우기 (명세 0-F) ----------

    @Test
    @DisplayName("이력서로 채우기는 202 로 검토를 시작한다. 시작했을 때도 끝났을 때도 프로필과 베이스는 그대로이고, 다시 부르면 AI 없이 200 이다")
    void importResume() throws Exception {
        verifyPhone();
        setOtherBase();
        jdbc.update("insert into career_profiles (user_id, career_years) values (?, 7)", userId);
        String before = profileAndBases();
        Gate gate = new Gate();
        ai.then(gate.holding(prompt ->
                answer("[\"BACKEND\"]", "2", "\"BACHELOR\"", "[{\"name\": \"Java\"}]", "[\"서울\"]", "[]", "[]")));

        String started = body(importResume(versionId).andExpect(status().isAccepted()));
        assertThat(JsonPath.<Map<String, Object>>read(started, "$.data"))
                .isEqualTo(Map.of("documentVersionId", versionId.intValue(), "status", "PROCESSING"));
        gate.awaitEntered(1);
        expectError(importResume(versionId), 409, "REVIEW_IN_PROGRESS")
                .andExpect(jsonPath("$.error.details.documentVersionId").value(versionId))
                .andExpect(jsonPath("$.error.details.startedAt").isString());
        assertThat(profileAndBases()).isEqualTo(before);
        gate.open();
        awaitEnd(versionId);

        load(versionId)
                .andExpect(jsonPath("$.data.status").value("DONE"))
                .andExpect(jsonPath("$.data.careerYears").value(2))
                .andExpect(jsonPath("$.data.isBase").value(false));
        assertThat(profileAndBases()).isEqualTo(before);
        assertThat(counted()).containsExactly(true);

        String again = body(importResume(versionId).andExpect(status().isOk()));
        assertThat(JsonPath.<Map<String, Object>>read(again, "$.data"))
                .isEqualTo(Map.of("documentVersionId", versionId.intValue(), "status", "DONE"));
        assertThat(ai.prompts()).hasSize(1);
    }

    @Test
    @DisplayName("베이스와 프로필이 없는 회원도 검토가 끝난 것만으로는 둘 다 생기지 않는다. 3번을 다 썼어도 되고 횟수를 세지 않는다")
    void importFirstResume() throws Exception {
        verifyPhone();
        useDailyLimit();
        ai.reply(EMPTY);

        importResume(versionId).andExpect(status().isAccepted());
        awaitEnd(versionId);

        load(versionId).andExpect(jsonPath("$.data.status").value("DONE"));
        assertThat(fixture.count("career_profiles")).isZero();
        assertThat(fixture.count("base_documents")).isZero();
        assertThat(counted()).containsExactly(true, true, true, false);
    }

    @Test
    @DisplayName("직접 쓴 결과만 있는 버전은 AI 로 검토해 새 버전에 붙이고, 그다음에는 그 새 버전을 200 으로 준다")
    void importManualVersion() throws Exception {
        verifyPhone();
        jdbc.update("update documents set last_version_no = 1 where id = ?", documentId);
        fixture.addReview(versionId, "MANUAL");
        ai.reply(EMPTY);

        importResume(versionId)
                .andExpect(status().isAccepted())
                .andExpect(jsonPath("$.data.documentVersionId").value(versionId));
        awaitEnd(versionId);

        Long added = jdbc.queryForObject(
                "select id from document_versions where document_id = ? and id <> ?",
                Long.class,
                documentId,
                versionId);
        load(versionId).andExpect(jsonPath("$.data.aiResultVersion.id").value(added));
        importResume(versionId)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.documentVersionId").value(added))
                .andExpect(jsonPath("$.data.status").value("DONE"));
        assertThat(ai.prompts()).hasSize(1);
    }

    @Test
    @DisplayName("휴대폰 인증 전 409, 이력서가 아니면 400, 남의 버전 404, 동의 전과 글자 없음은 409 이고 AI 를 부르지 않는다")
    void cannotImport() throws Exception {
        expectError(importResume(versionId), 409, "PHONE_NOT_VERIFIED");
        verifyPhone();

        for (String docType : List.of("PORTFOLIO", "COVER_LETTER", "ETC")) {
            Long version = fixture.addVersion(fixture.addDocument(userId, docType, docType), 1, null, "본문");
            expectError(importResume(version), 400, "NOT_A_RESUME");
        }
        Long others = fixture.addVersion(fixture.addDocument(fixture.createUser(), "RESUME", "남"), 1, null, "본문");
        expectError(importResume(others), 404, "NOT_FOUND");
        expectError(importResume(Long.MAX_VALUE), 404, "NOT_FOUND");
        expectError(importResume(null), 400, "VALIDATION_FAILED");
        mockMvc.perform(post("/api/v1/users/me/career-profile/resume-import")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"documentVersionId\": %d}".formatted(versionId)))
                .andExpect(status().isUnauthorized());

        Long failed = fixture.addVersion(documentId, 2, null, null);
        jdbc.update("update users set ai_consent_at = null where id = ?", userId);
        for (int i = 0; i < 2; i++) { // 잠금이 남았으면 둘째는 REVIEW_IN_PROGRESS 다
            expectError(importResume(failed), 409, "TEXT_NOT_EXTRACTED");
            expectError(importResume(versionId), 409, "AI_CONSENT_REQUIRED");
        }
        assertThat(ai.prompts()).isEmpty();
    }

    @Test
    @DisplayName("이력서로 채우기도 베이스가 있으면 하루 3번, 없어도 하루 전체 상한에 걸린다")
    void importLimits() throws Exception {
        verifyPhone();
        for (int i = 0; i < 20; i++) {
            addLog(null, "FAILED", false, "TIMEOUT");
        }
        expectError(importResume(versionId), 429, "DAILY_AI_CALL_LIMIT_EXCEEDED");

        jdbc.update("delete from ai_call_logs where user_id = ?", userId);
        setOtherBase();
        useDailyLimit();
        expectError(importResume(versionId), 429, "DAILY_LIMIT_EXCEEDED")
                .andExpect(jsonPath("$.error.details.usageType").value("BASE_REVIEW"))
                .andExpect(jsonPath("$.error.details.resetAt").exists());
        assertThat(ai.prompts()).isEmpty();
    }

    // ---------- 실패 ----------

    @Test
    @DisplayName("AI 가 실패하면 FAILED 이고 횟수를 세지 않으며, 다시 검토해 성공하면 DONE 이다")
    void failThenRetry() throws Exception {
        setOtherBase();
        ai.fail(AiFailure.TIMEOUT).reply("{}").reply(EMPTY);

        for (int i = 0; i < 2; i++) { // 부르지 못한 것과 모양이 틀린 답
            startAndWait(versionId);
            load(versionId)
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.data.id").value((Object) null))
                    .andExpect(jsonPath("$.data.status").value("FAILED"));
            detailReview(versionId, null, null, "FAILED");
        }
        startAndWait(versionId);

        load(versionId).andExpect(jsonPath("$.data.status").value("DONE"));
        assertThat(counted()).containsExactly(false, false, true);
    }

    @Test
    @DisplayName("끝을 적지 못한 IN_PROGRESS 기록은 실패로 보지 않고, 그 앞에 끝난 기록을 본다")
    void inProgressLogIsNotFailure() throws Exception {
        addLog(versionId, "FAILED", false, "IN_PROGRESS");
        expectError(load(versionId), 404, "REVIEW_NOT_FOUND");
        assertThat(JsonPath.<Object>read(body(detail()), "$.data.versions[0].review"))
                .isNull();

        Long v2 = fixture.addVersion(documentId, 2, null, "본문");
        addLog(v2, "FAILED", false, "TIMEOUT");
        addLog(v2, "FAILED", false, "IN_PROGRESS");
        load(v2).andExpect(jsonPath("$.data.status").value("FAILED"));

        // 첫 베이스가 될 검토는 시작 기록의 값이 다르다
        Long v3 = fixture.addVersion(documentId, 3, null, "본문");
        addLog(v3, "FAILED", false, "IN_PROGRESS_SKIPPING_LIMIT");
        expectError(load(v3), 404, "REVIEW_NOT_FOUND");
    }

    @Test
    @DisplayName("202 를 준 뒤 다른 검토가 마지막 한 번을 먼저 쓰면, AI 를 부르지 않고 FAILED 로 남긴다. 하루 3번에 세지 않고 다시 검토할 수 있다")
    void limitAfterAccepted() throws Exception {
        setOtherBase();
        addLog(versionId, "SUCCESS", true, null);
        addLog(versionId, "SUCCESS", true, null);
        Long v2 = fixture.addVersion(documentId, 2, null, "본문");
        ai.reply(EMPTY);

        // 회원 행을 잡고 있으면 둘 다 미리 확인은 지나고, 부르기 직전의 확인에서 기다린다
        transaction.executeWithoutResult(status -> {
            jdbc.queryForObject("select id from users where id = ? for update", Long.class, userId);
            try {
                start(versionId).andExpect(status().isAccepted());
                start(v2).andExpect(status().isAccepted());
            } catch (Exception e) {
                throw new IllegalStateException(e);
            }
        });
        awaitEnd(versionId);
        awaitEnd(v2);

        assertThat(ai.prompts()).hasSize(1);
        assertThat(counted()).containsExactlyInAnyOrder(true, true, true, false);
        Long loser = countReviews(versionId) == 0 ? versionId : v2;
        assertThat(countReviews(versionId) + countReviews(v2)).isEqualTo(1);
        load(loser)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.id").value((Object) null))
                .andExpect(jsonPath("$.data.status").value("FAILED"));
        // 409 가 아니므로 잠금이 풀렸고, 이미 다 쓴 뒤에 시작하면 바로 429 라 기록이 더 쌓이지 않는다
        expectError(start(loser), 429, "DAILY_LIMIT_EXCEEDED");
        assertThat(counted()).hasSize(4);

        // 다음 날처럼 횟수가 다시 생기면 검토할 수 있다
        jdbc.update("update ai_call_logs set started_at = started_at - interval 1 day where user_id = ?", userId);
        ai.reply(EMPTY);
        startAndWait(loser);
        load(loser).andExpect(jsonPath("$.data.status").value("DONE"));
    }

    @Test
    @DisplayName("202 를 준 뒤 횟수 초과로 멈췄어도, 그 사이 잠금을 잃었거나 버전이 지워졌으면 실패로 적지 않는다")
    void rejectedButLockLostOrDeleted() throws Exception {
        setOtherBase();
        Long lost = fixture.addVersion(documentId, 2, null, "본문");
        Long deleted = fixture.addVersion(documentId, 3, null, "본문");
        String otherLock = "other|" + lost + "|2026-12-26T10:00:00";
        // 실패를 적으려고 잠금을 확인하기 직전에 바뀐 것과 같다
        doAnswer(call -> {
                    ReviewLock lock = call.getArgument(0);
                    if (lock.versionId().equals(lost)) {
                        redis.opsForValue().set("lock:review:" + lost, otherLock);
                    } else {
                        jdbc.update("delete from document_versions where id = ?", deleted);
                    }
                    return call.callRealMethod();
                })
                .when(locks)
                .isHeld(any());

        transaction.executeWithoutResult(status -> {
            jdbc.queryForObject("select id from users where id = ? for update", Long.class, userId);
            try {
                start(lost).andExpect(status().isAccepted());
                start(deleted).andExpect(status().isAccepted());
            } catch (Exception e) {
                throw new IllegalStateException(e);
            }
            useDailyLimit();
        });
        awaitEnd(lost);
        awaitEnd(deleted);

        assertThat(ai.prompts()).isEmpty();
        assertThat(counted()).containsExactly(true, true, true);
        assertThat(redis.opsForValue().get("lock:review:" + lost)).isEqualTo(otherLock); // 남의 잠금은 풀지 않는다
        redis.delete("lock:review:" + lost);
        expectError(load(lost), 404, "REVIEW_NOT_FOUND");
        expectError(load(deleted), 404, "NOT_FOUND");
    }

    @Test
    @DisplayName("멈춘 검토의 실패 기록은 잠금을 풀기 전에 남아, 조회가 PROCESSING 에서 바로 FAILED 로 바뀐다")
    void rejectedIsRecordedBeforeRelease() throws Exception {
        setOtherBase();
        List<Integer> failuresAtRelease = new CopyOnWriteArrayList<>();
        doAnswer(call -> {
                    failuresAtRelease.add(jdbc.queryForObject(
                            "select count(*) from ai_call_logs where document_version_id = ?"
                                    + " and error_code = 'DAILY_LIMIT_EXCEEDED'",
                            Integer.class,
                            versionId));
                    Object result = call.callRealMethod();
                    releasedOf(versionId).release();
                    return result;
                })
                .when(locks)
                .release(any());

        transaction.executeWithoutResult(status -> {
            jdbc.queryForObject("select id from users where id = ? for update", Long.class, userId);
            try {
                start(versionId).andExpect(status().isAccepted());
            } catch (Exception e) {
                throw new IllegalStateException(e);
            }
            useDailyLimit();
        });
        awaitEnd(versionId);

        assertThat(failuresAtRelease).containsExactly(1);
        load(versionId).andExpect(jsonPath("$.data.status").value("FAILED"));
    }

    @Test
    @DisplayName("202 를 준 뒤 멈춘 검토는 하루 3번에는 세지 않지만 하루 전체 상한에는 한 번으로 센다")
    void rejectedCountsTowardTotalLimit() throws Exception {
        setOtherBase();
        transaction.executeWithoutResult(status -> {
            jdbc.queryForObject("select id from users where id = ? for update", Long.class, userId);
            try {
                start(versionId).andExpect(status().isAccepted());
            } catch (Exception e) {
                throw new IllegalStateException(e);
            }
            useDailyLimit();
        });
        awaitEnd(versionId);
        assertThat(counted()).containsExactly(true, true, true, false);
        for (int i = 0; i < 16; i++) { // 멈춘 검토까지 더해 20
            addLog(null, "FAILED", false, "TIMEOUT");
        }

        // 하루 3번을 건너뛰는 첫 베이스 검토라 전체 상한에만 걸린다
        Long portfolio = fixture.addVersion(fixture.addDocument(userId, "PORTFOLIO", "포트폴리오"), 1, null, "본문");
        expectError(start(portfolio), 429, "DAILY_AI_CALL_LIMIT_EXCEEDED");
    }

    // ---------- 검토 중에 생기는 일 ----------

    @Test
    @DisplayName("검토 중에 버전을 지우면 결과를 버리고 횟수를 세지 않는다")
    void deletedWhileReviewing() throws Exception {
        setOtherBase();
        Long v2 = fixture.addVersion(documentId, 2, null, "본문");
        Gate gate = new Gate();
        ai.then(gate.holding(prompt -> EMPTY));
        start(v2).andExpect(status().isAccepted());
        gate.awaitEntered(1);

        perform(delete("/api/v1/documents/{id}/versions/{versionId}", documentId, v2))
                .andExpect(status().isNoContent());
        gate.open();
        awaitEnd(v2);

        expectError(load(v2), 404, "NOT_FOUND");
        assertThat(countReviews(v2)).isZero();
        assertThat(jdbc.queryForObject("select result from ai_call_logs where user_id = ?", String.class, userId))
                .isEqualTo("SUCCESS");
        assertThat(counted()).containsExactly(false);
    }

    @Test
    @DisplayName("잠금이 먼저 풀려 다른 검토가 결과를 저장했으면, 늦은 답은 버리고 횟수를 세지 않는다")
    void reviewedByOther() throws Exception {
        setOtherBase();
        Gate gate = new Gate();
        ai.then(gate.holding(prompt -> EMPTY));
        start(versionId).andExpect(status().isAccepted());
        gate.awaitEntered(1);

        Long first = fixture.addReview(versionId, "AI");
        gate.open();
        awaitEnd(versionId);

        assertThat(reviewIdOf(versionId)).isEqualTo(first);
        assertThat(versionCount()).isEqualTo(1);
        assertThat(counted()).containsExactly(false);
        load(versionId).andExpect(jsonPath("$.data.status").value("DONE"));
    }

    @Test
    @DisplayName("AI 를 부르기 전에 버전이 지워지면 AI 를 부르지 않고 잠금을 푼다")
    void deletedBeforeCall() throws Exception {
        Long v2 = fixture.addVersion(documentId, 2, null, "본문");
        transaction.executeWithoutResult(status -> {
            jdbc.queryForObject("select id from users where id = ? for update", Long.class, userId);
            try {
                start(v2).andExpect(status().isAccepted());
            } catch (Exception e) {
                throw new IllegalStateException(e);
            }
            jdbc.update("delete from document_versions where id = ?", v2);
        });
        awaitEnd(v2);

        assertThat(ai.prompts()).isEmpty();
        assertThat(counted()).isEmpty();
    }

    @Test
    @DisplayName("직접 쓴 버전을 AI 로 검토하면 실패할 때는 그대로 두고, 성공하면 같은 파일로 새 버전을 만들어 붙인다")
    void reviewManualVersion() throws Exception {
        jdbc.update("update documents set last_version_no = 1 where id = ?", documentId);
        Long manualId = fixture.addReview(versionId, "MANUAL");
        fixture.setBase(userId, "RESUME", versionId);
        Gate gate = new Gate();
        ai.fail(AiFailure.TIMEOUT).then(gate.holding(prompt -> EMPTY));

        startAndWait(versionId);
        load(versionId)
                .andExpect(jsonPath("$.data.status").value("FAILED"))
                .andExpect(jsonPath("$.data.id").value(manualId))
                .andExpect(jsonPath("$.data.method").value("MANUAL"));
        detailReview(versionId, manualId, "MANUAL", "FAILED");
        baseReview("FAILED", manualId);
        assertThat(versionCount()).isEqualTo(1);

        start(versionId).andExpect(status().isAccepted());
        gate.awaitEntered(1);
        baseReview("PROCESSING", manualId);
        gate.open();
        awaitEnd(versionId);

        Map<String, Object> added = jdbc.queryForMap(
                "select id, version_no, stored_file_id, memo from document_versions where document_id = ? and id <> ?",
                documentId,
                versionId);
        Long v2 = (Long) added.get("id");
        assertThat(added)
                .containsEntry("version_no", 2)
                .containsEntry("stored_file_id", fixture.fileIdOf(versionId))
                .containsEntry("memo", "v1을 AI로 검토");
        load(versionId)
                .andExpect(jsonPath("$.data.status").value("DONE"))
                .andExpect(jsonPath("$.data.method").value("MANUAL"))
                .andExpect(jsonPath("$.data.isBase").value(true))
                .andExpect(jsonPath("$.data.aiResultVersion.id").value(v2))
                .andExpect(jsonPath("$.data.aiResultVersion.versionNo").value(2));
        baseReview("DONE", manualId);

        // 같은 파일의 AI 결과가 있으니 다시 부르지 않고 그 버전의 결과를 준다
        start(versionId)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.documentVersionId").value(v2))
                .andExpect(jsonPath("$.data.method").value("AI"))
                .andExpect(jsonPath("$.data.status").value("DONE"));
        assertThat(ai.prompts()).hasSize(2);
        assertThat(versionCount()).isEqualTo(2);
    }

    @Test
    @DisplayName("검토 중에 직접 쓰기를 저장하면 직접 쓴 결과를 지키고 AI 결과는 새 버전에 붙인다")
    void writtenWhileReviewing() throws Exception {
        jdbc.update("update documents set last_version_no = 1 where id = ?", documentId);
        Gate gate = new Gate();
        ai.then(gate.holding(prompt -> EMPTY));
        start(versionId).andExpect(status().isAccepted());
        gate.awaitEntered(1);

        perform(post("/api/v1/document-versions/{id}/reviews", versionId).content("""
                        {"method": "MANUAL", "jobCategories": [], "regionIds": [], "skills": [],
                         "talentTagIds": [], "experiences": ["직접 쓴 경험"]}"""))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.data.status").value("DONE"));
        gate.open();
        awaitEnd(versionId);

        load(versionId)
                .andExpect(jsonPath("$.data.method").value("MANUAL"))
                .andExpect(jsonPath("$.data.experiences[0].content").value("직접 쓴 경험"))
                .andExpect(jsonPath("$.data.aiResultVersion.versionNo").value(2));
    }

    // ---------- 자동 검토 ----------

    @Test
    @DisplayName("그 종류의 첫 문서를 올리면 자동으로 검토하고 횟수를 세지 않는다. 둘째 문서와 기타는 하지 않는다")
    void autoReview() throws Exception {
        ai.reply(EMPTY);

        String response = body(upload("PORTFOLIO", TestFiles.pdf())
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.data.autoBase").value(true))
                .andExpect(jsonPath("$.data.reviewStatus").value("PROCESSING")));
        Long uploaded = JsonPath.<Integer>read(response, "$.data.version.id").longValue();
        awaitEnd(uploaded);

        load(uploaded)
                .andExpect(jsonPath("$.data.status").value("DONE"))
                .andExpect(jsonPath("$.data.isBase").value(false)); // 확인하고 저장하기 전에는 베이스가 아니다
        assertThat(ai.prompts().getFirst().content()).isEqualTo(TestFiles.TEXT);
        assertThat(counted()).containsExactly(false);

        expectNotReviewed(upload("PORTFOLIO", TestFiles.pdf()));
        expectNotReviewed(upload("ETC", TestFiles.pdf()));
        assertThat(ai.prompts()).hasSize(1);
    }

    @Test
    @DisplayName("오늘 3번을 다 썼어도 그 종류의 첫 문서를 올리면 자동 검토가 끝까지 된다")
    void autoReviewSkipsLimit() throws Exception {
        useDailyLimit();
        ai.reply(EMPTY);

        String response = body(upload("PORTFOLIO", TestFiles.pdf())
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.data.reviewStatus").value("PROCESSING")));
        Long uploaded = JsonPath.<Integer>read(response, "$.data.version.id").longValue();
        awaitEnd(uploaded);

        load(uploaded).andExpect(jsonPath("$.data.status").value("DONE"));
        assertThat(counted()).containsExactly(true, true, true, false);
    }

    @Test
    @DisplayName("동의 전이거나, 글자를 뽑지 못했거나, 횟수가 찼거나, Redis 가 끊겨도 올리기는 성공하고 자동 검토만 하지 않는다")
    void uploadWithoutReview() throws Exception {
        expectNotReviewed(upload("PORTFOLIO", TestFiles.blankPdf()));
        jdbc.update("update users set ai_consent_at = null where id = ?", userId);
        expectNotReviewed(upload("COVER_LETTER", TestFiles.pdf()));

        jdbc.update("update users set ai_consent_at = now(6) where id = ?", userId);
        jdbc.update("delete from documents where user_id = ?", userId);
        for (int i = 0; i < 20; i++) {
            addLog(null, "FAILED", false, "TIMEOUT");
        }
        expectNotReviewed(upload("COVER_LETTER", TestFiles.pdf()));

        jdbc.update("delete from ai_call_logs where user_id = ?", userId);
        doThrow(new RedisConnectionFailureException("끊김")).when(locks).acquire(any());
        expectNotReviewed(upload("PORTFOLIO", TestFiles.pdf()));
        assertThat(ai.prompts()).isEmpty();
    }

    // ---------- Redis ----------

    @Test
    @DisplayName("Redis 가 잠금을 잡고도 답이 늦어 예외가 나면, 잠금을 풀고 원래 예외를 던진다")
    void acquiredButNoAnswer() throws Exception {
        RedisConnectionFailureException late = new RedisConnectionFailureException("답이 늦음");
        doAnswer(call -> {
                    call.callRealMethod();
                    throw late;
                })
                .when(locks)
                .acquire(any());

        assertThatThrownBy(() -> service.start(userId, versionId)).isSameAs(late);
        load(versionId).andExpect(status().isNotFound());

        // 푸는 것까지 실패해도 원래 예외가 나간다
        doThrow(new RedisConnectionFailureException("아직 끊김")).when(locks).release(any());
        assertThatThrownBy(() -> service.start(userId, versionId)).isSameAs(late);
        redis.delete("lock:review:" + versionId);
        assertThat(ai.prompts()).isEmpty();
    }

    @Test
    @DisplayName("Redis 가 끊겨도 문서 상세와 검토 결과는 열린다")
    void readWithoutRedis() throws Exception {
        Long reviewId = fixture.addReview(versionId, "AI");
        doThrow(new RedisConnectionFailureException("끊김")).when(locks).findInProgress(any());

        load(versionId)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("DONE"));
        detailReview(versionId, reviewId, "AI", "DONE");
    }

    @Test
    @DisplayName("조회하는 사이에 검토가 끝나도 검토한 적 없음이 아니라 DONE 으로 보인다")
    void finishedWhileReading() throws Exception {
        Long v2 = fixture.addVersion(documentId, 2, null, "본문");
        doAnswer(call -> {
                    // 잠금을 읽기 바로 전에 다른 연결에서 결과를 커밋하고 잠금을 푼 것과 같다
                    Set<Long> versionIds = Set.copyOf(call.getArgument(0));
                    CompletableFuture.runAsync(() -> versionIds.stream()
                                    .filter(id -> countReviews(id) == 0)
                                    .forEach(id -> fixture.addReview(id, "AI")))
                            .orTimeout(20, TimeUnit.SECONDS)
                            .join();
                    return Set.of();
                })
                .when(locks)
                .findInProgress(any());

        load(versionId).andExpect(jsonPath("$.data.status").value("DONE"));
        String detail = body(detail());
        assertThat(JsonPath.<List<String>>read(detail, "$.data.versions[*].review.status"))
                .containsExactly("DONE", "DONE");
        assertThat(countReviews(v2)).isEqualTo(1);
    }

    @Test
    @DisplayName("잠금은 AI 제한 시간보다 1분 길게 남고, 내가 잡은 것만 푼다")
    void lockOwner() {
        ReviewLock mine = ReviewLock.of(versionId, LocalDateTime.of(2026, 12, 24, 10, 0));
        ReviewLock late = ReviewLock.of(versionId, LocalDateTime.of(2026, 12, 24, 11, 0));

        assertThat(locks.acquire(mine)).isEmpty();
        assertThat(redis.getExpire("lock:review:" + versionId, TimeUnit.SECONDS))
                .isBetween(120L, 180L);
        assertThat(locks.acquire(late)).contains(mine);
        locks.release(late);
        assertThat(locks.findInProgress(List.of(versionId, versionId + 1))).containsExactly(versionId);
        locks.release(mine);
        assertThat(locks.findInProgress(List.of(versionId))).isEmpty();
    }

    // ---------- 도우미 ----------

    /** AI 를 부른 순간을 알리고, 열어 줄 때까지 답을 붙잡는다. */
    private static final class Gate {

        private final BlockingQueue<Boolean> entered = new LinkedBlockingQueue<>();
        private final CountDownLatch opened = new CountDownLatch(1);

        Function<AiPrompt, AiReply> holding(Function<AiPrompt, String> answer) {
            return prompt -> {
                String json = answer.apply(prompt);
                entered.add(true);
                try {
                    assertThat(opened.await(20, TimeUnit.SECONDS)).isTrue();
                } catch (InterruptedException e) {
                    throw new IllegalStateException(e);
                }
                return new AiReply(json, ScriptedAiClient.MODEL, 100, 20);
            };
        }

        void awaitEntered(int count) throws InterruptedException {
            for (int i = 0; i < count; i++) {
                assertThat(entered.poll(20, TimeUnit.SECONDS)).isNotNull();
            }
        }

        void open() {
            opened.countDown();
        }
    }

    /** 이 버전의 검토가 끝나 잠금이 풀릴 때까지 기다린다. */
    private void awaitEnd(Long version) throws InterruptedException {
        assertThat(releasedOf(version).tryAcquire(20, TimeUnit.SECONDS))
                .as("검토가 끝나지 않음")
                .isTrue();
    }

    private Semaphore releasedOf(Long version) {
        return released.computeIfAbsent(version, id -> new Semaphore(0));
    }

    private void startAndWait(Long version) throws Exception {
        releasedOf(version).drainPermits(); // 앞서 시작하지 못한 요청이 잠금을 푼 신호
        start(version).andExpect(status().isAccepted());
        awaitEnd(version);
    }

    /** 다른 이력서를 베이스로 정해, 이 테스트의 검토가 첫 베이스가 아니게 한다. */
    private void setOtherBase() {
        Long other = fixture.addVersion(fixture.addDocument(userId, "RESUME", "베이스"), 1, null, "본문");
        fixture.addReview(other, "MANUAL");
        fixture.setBase(userId, "RESUME", other);
    }

    /** 베이스 검토의 하루 3번을 다 쓴 것으로 만든다. */
    private void useDailyLimit() {
        for (int i = 0; i < 3; i++) {
            addLog(versionId, "SUCCESS", true, null);
        }
    }

    private void addLog(Long version, String result, boolean counted, String errorCode) {
        jdbc.update(
                "insert into ai_call_logs (user_id, call_type, document_version_id, result, counted, error_code,"
                        + " started_at, finished_at) values (?, 'BASE_REVIEW', ?, ?, ?, ?, now(6), now(6))",
                userId,
                version,
                result,
                counted,
                errorCode);
    }

    /** 내 호출 기록을 부른 순서대로, 횟수에 넣었는지만. */
    private List<Boolean> counted() {
        return jdbc.queryForList(
                "select counted from ai_call_logs where user_id = ? order by id", Boolean.class, userId);
    }

    private int countReviews(Long version) {
        return jdbc.queryForObject(
                "select count(*) from normalized_documents where document_version_id = ?", Integer.class, version);
    }

    private int versionCount() {
        return jdbc.queryForObject(
                "select count(*) from document_versions where document_id = ?", Integer.class, documentId);
    }

    private Long reviewIdOf(Long version) {
        return jdbc.queryForObject(
                "select id from normalized_documents where document_version_id = ?", Long.class, version);
    }

    private static String answer(
            String jobCategories,
            String careerYears,
            String education,
            String skills,
            String regions,
            String experiences,
            String talentTags) {
        return """
                {"jobCategories": %s, "careerYears": %s, "education": %s, "skills": %s, "regions": %s,
                 "experiences": %s, "talentTags": %s}
                """.formatted(jobCategories, careerYears, education, skills, regions, experiences, talentTags);
    }

    private void detailReview(Long version, Long reviewId, String method, String status) throws Exception {
        String path = "$.data.versions[?(@.id == %d)].review".formatted(version);
        Map<String, Object> review =
                JsonPath.<List<Map<String, Object>>>read(body(detail()), path).getFirst();
        assertThat(review)
                .containsEntry("id", reviewId == null ? null : reviewId.intValue())
                .containsEntry("method", method)
                .containsEntry("status", status);
    }

    private void baseReview(String status, Long reviewId) throws Exception {
        perform(get("/api/v1/base-documents"))
                .andExpect(jsonPath("$.data.RESUME.review.status").value(status))
                .andExpect(jsonPath("$.data.RESUME.review.id").value(reviewId));
    }

    private static void expectNotReviewed(ResultActions result) throws Exception {
        result.andExpect(status().isCreated())
                .andExpect(jsonPath("$.data.reviewStatus").value((Object) null));
    }

    private ResultActions upload(String docType, byte[] file) throws Exception {
        return mockMvc.perform(multipart("/api/v1/documents")
                .file(new MockMultipartFile("file", "file.pdf", null, file))
                .param("docType", docType)
                .param("name", "올린 문서")
                .with(authentication(login())));
    }

    private ResultActions detail() throws Exception {
        return perform(get("/api/v1/documents/{id}", documentId)).andExpect(status().isOk());
    }

    private ResultActions start(Long version) throws Exception {
        return perform(post("/api/v1/document-versions/{id}/reviews", version).content("{\"method\": \"AI\"}"));
    }

    private void verifyPhone() {
        jdbc.update("update users set phone_verified_at = now(6) where id = ?", userId);
    }

    private String profileAndBases() throws Exception {
        return body(perform(get("/api/v1/users/me/career-profile"))) + body(perform(get("/api/v1/base-documents")));
    }

    private ResultActions importResume(Long version) throws Exception {
        return perform(post("/api/v1/users/me/career-profile/resume-import")
                .content("{\"documentVersionId\": %d}".formatted(version)));
    }

    private ResultActions load(Long version) throws Exception {
        return perform(get("/api/v1/document-versions/{id}/review", version));
    }

    private ResultActions perform(AbstractMockHttpServletRequestBuilder<?> request) throws Exception {
        return mockMvc.perform(request.contentType(MediaType.APPLICATION_JSON).with(authentication(login())));
    }

    private UsernamePasswordAuthenticationToken login() {
        return UsernamePasswordAuthenticationToken.authenticated(new LoginUser(userId), null, List.of());
    }

    private static String body(ResultActions result) throws Exception {
        return result.andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
    }

    private static ResultActions expectError(ResultActions result, int status, String code) throws Exception {
        return result.andExpect(status().is(status))
                .andExpect(jsonPath("$.error.code").value(code));
    }

    /** 테스트마다 대본을 갈아 끼우는 가짜 AI. */
    static class FakeAi implements AiClient {

        private volatile ScriptedAiClient current;

        @Override
        public AiReply ask(AiPrompt prompt) {
            return current.ask(prompt);
        }
    }

    @TestConfiguration
    static class FakeAiConfig {

        @Bean
        @Primary
        FakeAi fakeAi() {
            return new FakeAi();
        }
    }
}
