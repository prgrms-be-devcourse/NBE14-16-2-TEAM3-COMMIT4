package com.back.domain.analysis.controller;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.reset;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.back.domain.ai.client.AiCallException;
import com.back.domain.ai.client.AiClient;
import com.back.domain.ai.client.AiFailure;
import com.back.domain.ai.client.AiPrompt;
import com.back.domain.ai.client.AiReply;
import com.back.domain.ai.entity.AiCallType;
import com.back.domain.ai.service.AiUsageService;
import com.back.domain.analysis.repository.AnalysisLockRepository;
import com.back.domain.analysis.service.AnalysisRequestService;
import com.back.domain.document.support.DocumentFixture;
import com.back.global.security.LoginUser;
import com.back.support.IntegrationTest;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import java.nio.charset.StandardCharsets;
import java.text.Normalizer;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.function.Function;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.dao.QueryTimeoutException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/** 맞춤 서류 분석 요청과 진행 상태 (API 명세 4-5, 4-8). AI 는 가짜다. 분석은 다른 스레드에서 돌아서 @Transactional 을 붙이지 않는다. */
@IntegrationTest
@AutoConfigureMockMvc
@ExtendWith(OutputCaptureExtension.class)
class AnalysisRequestTest {

    private static final String RESUME_TEXT = "Java 로 결제 서버를 3년 운영했습니다.";

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private StringRedisTemplate redis;

    @Autowired
    private MeterRegistry meterRegistry;

    @Autowired
    private AnalysisRequestService requestService;

    @MockitoBean
    private AiClient aiClient;

    @MockitoSpyBean
    private AiUsageService aiUsageService;

    @MockitoSpyBean
    private AnalysisLockRepository lockRepository;

    private final List<AiPrompt> prompts = new CopyOnWriteArrayList<>();

    private DocumentFixture fixture;
    private Long userId;
    private Long postingId;
    private Long resumeVersionId;
    private final List<Long> requirementIds = new ArrayList<>();

    @BeforeEach
    void setUp(@Value("${app.storage.path}") String folder) throws Exception {
        fixture = new DocumentFixture(jdbc, folder);
        userId = user();
        postingId = fixture.addPosting(null, "토스", "Server Developer");
        jdbc.update("update job_postings set content_hash = ? where id = ?", "a".repeat(64), postingId);
        requirementIds.add(requirement("REQUIRED", "Java 3년 이상", 0));
        requirementIds.add(requirement("REQUIRED", "AWS 운영 경험", 1));
        requirementIds.add(requirement("PREFERRED", "Kafka 경험", 2));
        resumeVersionId = version(userId, "RESUME", RESUME_TEXT);
    }

    @AfterEach
    void tearDown() throws Exception {
        // 끝나지 않은 분석이 지워진 행을 저장하지 않게 기다린다.
        awaitFinished();
        jdbc.update("delete from ai_call_logs where user_id = ?", userId);
        fixture.clean();
    }

    @Test
    @DisplayName("접수하면 202, 끝나면 결과와 일치율, 한 줄 평가, 읽은 문서를 저장하고 상태가 DONE 이다")
    void savesResultWithMatchRateAndVerdict() throws Exception {
        aiAnswers(prompt -> answer(
                item(0, "CONFIRMED", "결제 서버를 3년 운영", "RESUME", null),
                item(1, "NOT_FOUND", null, null, "AWS 를 써 봤다면 적어 보세요."),
                item(2, "NOT_FOUND", null, null, null)));

        start(body(resumeVersionId, false))
                .andExpect(status().isAccepted())
                .andExpect(jsonPath("$.data.postingId").value(postingId.intValue()))
                .andExpect(jsonPath("$.data.status").value("PENDING"))
                .andExpect(jsonPath("$.data.startedAt").exists())
                .andExpect(jsonPath("$.data.reused").value(false));

        JsonNode current = awaitFinished();
        assertThat(current.path("status").asString()).isEqualTo("DONE");
        assertThat(current.path("postingId").asLong()).isEqualTo(postingId);
        assertThat(current.path("finishedAt").asString()).isNotBlank();

        perform(get("/api/v1/analyses/" + current.path("analysisId").asLong()))
                .andExpect(jsonPath("$.data.requiredMatchRate").value(50.0))
                .andExpect(jsonPath("$.data.verdict").value("ALMOST"))
                .andExpect(jsonPath("$.data.items.length()").value(3))
                .andExpect(jsonPath("$.data.items[0].postingQuote").value("Java 3년 이상"))
                .andExpect(jsonPath("$.data.items[0].evidence.quote").value("결제 서버를 3년 운영"))
                .andExpect(jsonPath("$.data.items[1].suggestion.text").value("AWS 를 써 봤다면 적어 보세요."))
                .andExpect(jsonPath("$.data.documents[0].label").value("이력서 v1"))
                .andExpect(jsonPath("$.data.documents[0].fileAvailable").value(true));
        assertThat(prompts.getFirst().content()).contains(RESUME_TEXT, "Java 3년 이상");
        assertThat(logs()).containsExactly("SUCCESS:1");
    }

    @Test
    @DisplayName("같은 묶음의 결과가 있으면 AI 를 부르지 않고 200 으로 준다. 다시 분석을 고르면 새로 부른다")
    void reusesDoneResultWithoutAiCall() throws Exception {
        aiAnswersNothingFound();
        start(body(resumeVersionId, false)).andExpect(status().isAccepted());
        long first = awaitFinished().path("analysisId").asLong();

        start(body(resumeVersionId, false))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.id").value((int) first))
                .andExpect(jsonPath("$.data.reused").value(true))
                .andExpect(jsonPath("$.data.items.length()").value(3));
        assertThat(prompts).hasSize(1);

        start(body(resumeVersionId, true)).andExpect(status().isAccepted());
        assertThat(awaitFinished().path("analysisId").asLong()).isNotEqualTo(first);
        assertThat(prompts).hasSize(2);
    }

    @Test
    @DisplayName("공고 내용이 바뀌면 다른 묶음이다")
    void changedContentIsNewBundle() throws Exception {
        aiAnswersNothingFound();
        start(body(resumeVersionId, false)).andExpect(status().isAccepted());
        awaitFinished();

        jdbc.update("update job_postings set content_hash = ? where id = ?", "b".repeat(64), postingId);

        start(body(resumeVersionId, false)).andExpect(status().isAccepted());
        awaitFinished();
        assertThat(prompts).hasSize(2);
    }

    @Test
    @DisplayName("내 문서 버전과 공고 안 버전은 id 가 같아도 다른 묶음이고, 공고 안 버전은 이름에 둘 다 적는다")
    void sameIdDifferentSourceIsNewBundle() throws Exception {
        aiAnswersNothingFound();
        Long applicationId = fixture.addApplication(userId, postingId);
        Long attached = fixture.attach(applicationId, "RESUME", resumeVersionId);
        Long fileId = fixture.fileIdOf(resumeVersionId);
        jdbc.update(
                "insert into application_document_versions (id, application_document_id, version_no, stored_file_id)"
                        + " values (?, ?, 2, ?)",
                resumeVersionId,
                attached,
                fileId);
        start(body(resumeVersionId, false)).andExpect(status().isAccepted());
        awaitFinished();

        start(body(resumeVersionId, false).replace("DOCUMENT_VERSION", "APPLICATION_VERSION"))
                .andExpect(status().isAccepted());

        long analysisId = awaitFinished().path("analysisId").asLong();
        assertThat(prompts).hasSize(2);
        perform(get("/api/v1/analyses/" + analysisId))
                .andExpect(jsonPath("$.data.documents[0].label").value("이력서 v1, 공고 안 v2"))
                .andExpect(jsonPath("$.data.applicationId").value(applicationId.intValue()));
    }

    @Test
    @DisplayName("글자를 못 읽은 문서, 요건 정리 실패, 필수 요건 없음은 AI 를 부르지 않고 분석 불가로 저장하며 횟수를 쓰지 않는다")
    void unavailableDoesNotCallOrCount() throws Exception {
        Long unreadable = version(userId, "PORTFOLIO", null);
        assertUnavailable(
                body(resumeVersionId, false)
                        .replace(
                                "\"PORTFOLIO\": null",
                                "\"PORTFOLIO\": {\"source\": \"DOCUMENT_VERSION\", \"versionId\": " + unreadable + "}"),
                "글자를 읽지 못한 문서가 있어요.");

        jdbc.update("update job_postings set requirement_status = 'FAILED' where id = ?", postingId);
        assertUnavailable(body(resumeVersionId, false), "공고의 요건을 정리하지 못했어요.");

        jdbc.update("update job_postings set requirement_status = 'DONE' where id = ?", postingId);
        jdbc.update("delete from posting_requirements where posting_id = ? and kind = 'REQUIRED'", postingId);
        assertUnavailable(body(resumeVersionId, false), "공고에 필수 요건이 없어요.");

        assertThat(prompts).isEmpty();
        assertThat(logs()).isEmpty();
    }

    /** 다시 요청해도 저장된 분석 불가를 쓰지 않고 새로 본다. */
    private void assertUnavailable(String body, String reason) throws Exception {
        start(body).andExpect(status().isAccepted());
        JsonNode current = awaitFinished();
        assertThat(current.path("status").asString()).isEqualTo("UNAVAILABLE");
        perform(get("/api/v1/analyses/" + current.path("analysisId").asLong()))
                .andExpect(jsonPath("$.data.unavailableReason").value(reason))
                .andExpect(jsonPath("$.data.documents[0].label").value("이력서 v1"));
        start(body).andExpect(status().isAccepted());
        assertThat(awaitFinished().path("analysisId").asLong())
                .isNotEqualTo(current.path("analysisId").asLong());
    }

    @Test
    @DisplayName("문서를 고르지 않았거나 동의, 횟수, 상한, 요건이 안 되면 AI 를 부르지 않고 잠금을 남기지 않는다")
    void rejectsWithoutConsentLimitCapOrRequirements() throws Exception {
        start("{\"postingId\": %d, \"documents\": {\"RESUME\": null}}".formatted(postingId))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.code").value("NO_DOCUMENT_SELECTED"));
        start("{\"postingId\": %d}".formatted(postingId))
                .andExpect(jsonPath("$.error.code").value("NO_DOCUMENT_SELECTED"));

        jdbc.update("update users set ai_consent_at = null where id = ?", userId);
        rejected(409, "AI_CONSENT_REQUIRED");
        jdbc.update("update users set ai_consent_at = now() where id = ?", userId);

        insertLogs("ANALYSIS", "SUCCESS", true, 5);
        rejected(429, "DAILY_LIMIT_EXCEEDED");
        jdbc.update("delete from ai_call_logs where user_id = ?", userId);

        insertLogs("BASE_REVIEW", "FAILED", false, 20);
        rejected(429, "DAILY_AI_CALL_LIMIT_EXCEEDED");
        jdbc.update("delete from ai_call_logs where user_id = ?", userId);

        jdbc.update("update job_postings set requirement_status = 'PENDING' where id = ?", postingId);
        rejected(409, "REQUIREMENTS_NOT_READY");

        assertThat(prompts).isEmpty();
        assertThat(current().isNull()).isTrue();
    }

    @Test
    @DisplayName("남의 문서, 남의 공고, 다른 공고의 공고 안 버전은 404 이고 칸과 종류가 다르면 400 이다")
    void othersDocumentOrPostingIs404() throws Exception {
        Long stranger = user();
        Long others = version(stranger, "RESUME", RESUME_TEXT);
        start(body(others, false)).andExpect(status().isNotFound());

        Long otherPosting = fixture.addPosting(null, "당근", "Backend");
        Long attached = fixture.attach(fixture.addApplication(userId, otherPosting), "RESUME", resumeVersionId);
        Long applicationVersion = fixture.addApplicationVersion(attached, 2, fixture.fileIdOf(resumeVersionId));
        start(body(applicationVersion, false).replace("DOCUMENT_VERSION", "APPLICATION_VERSION"))
                .andExpect(status().isNotFound());

        // 같은 공고에 지원한 다른 사람의 공고 안 버전
        Long strangerAttached = fixture.attach(fixture.addApplication(stranger, postingId), "RESUME", others);
        Long strangersVersion = fixture.addApplicationVersion(strangerAttached, 2, fixture.fileIdOf(others));
        start(body(strangersVersion, false).replace("DOCUMENT_VERSION", "APPLICATION_VERSION"))
                .andExpect(status().isNotFound());

        start(body(version(userId, "PORTFOLIO", "글"), false)).andExpect(status().isBadRequest());

        jdbc.update(
                "update job_postings set owner_user_id = ?, source_type = 'USER' where id = ?", stranger, postingId);
        start(body(resumeVersionId, false)).andExpect(status().isNotFound());
        assertThat(prompts).isEmpty();
    }

    @Test
    @DisplayName("분석 중에는 PENDING 이고 두 번째 요청은 409 다. 끝나면 잠금이 풀려 다시 요청할 수 있다")
    void secondConcurrentRequestGets409() throws Exception {
        CountDownLatch release = new CountDownLatch(1);
        aiAnswers(prompt -> {
            await(release);
            return answer(
                    item(0, "NOT_FOUND", null, null, null),
                    item(1, "NOT_FOUND", null, null, null),
                    item(2, "NOT_FOUND", null, null, null));
        });
        start(body(resumeVersionId, false)).andExpect(status().isAccepted());

        JsonNode current = current();
        assertThat(current.path("status").asString()).isEqualTo("PENDING");
        assertThat(current.path("postingId").asLong()).isEqualTo(postingId);
        assertThat(current.path("analysisId").isNull()).isTrue();
        assertThat(current.path("finishedAt").isNull()).isTrue();
        start(body(resumeVersionId, true))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.error.code").value("ANALYSIS_IN_PROGRESS"))
                .andExpect(jsonPath("$.error.details.postingId").value(postingId.intValue()))
                .andExpect(jsonPath("$.error.details.startedAt").exists());

        release.countDown();
        assertThat(awaitFinished().path("status").asString()).isEqualTo("DONE");
        start(body(resumeVersionId, true)).andExpect(status().isAccepted());
        awaitFinished();
        assertThat(prompts).hasSize(2);
    }

    private void rejected(int status, String code) throws Exception {
        start(body(resumeVersionId, false))
                .andExpect(status().is(status))
                .andExpect(jsonPath("$.error.code").value(code));
    }

    private void insertLogs(String type, String result, boolean counted, int count) {
        for (int i = 0; i < count; i++) {
            jdbc.update(
                    "insert into ai_call_logs (user_id, call_type, result, counted, started_at, finished_at)"
                            + " values (?, ?, ?, ?, now(6), now(6))",
                    userId,
                    type,
                    result,
                    counted);
        }
    }

    private static void await(CountDownLatch latch) {
        try {
            assertThat(latch.await(20, TimeUnit.SECONDS)).isTrue();
        } catch (InterruptedException e) {
            throw new IllegalStateException(e);
        }
    }

    @Test
    @DisplayName("분석한 적이 없으면 data 가 null 이다")
    void currentIsNullWithoutHistory() throws Exception {
        assertThat(current().isNull()).isTrue();
    }

    @Test
    @DisplayName("AI 가 실패하면 예전 결과가 있어도 FAILED 이고 횟수를 쓰지 않으며, 잠금이 풀려 다시 요청할 수 있다")
    void currentIsFailedEvenWithOldResult() throws Exception {
        aiAnswersNothingFound();
        start(body(resumeVersionId, false)).andExpect(status().isAccepted());
        long old = awaitFinished().path("analysisId").asLong();

        aiAnswers(prompt -> {
            throw new AiCallException(AiFailure.TIMEOUT);
        });
        start(body(resumeVersionId, true)).andExpect(status().isAccepted());

        JsonNode failed = awaitFinished();
        assertThat(failed.path("status").asString()).isEqualTo("FAILED");
        assertThat(failed.path("postingId").asLong()).isEqualTo(postingId);
        assertThat(failed.path("analysisId").isNull()).isTrue();
        assertThat(failed.path("finishedAt").asString()).isNotBlank();
        perform(get("/api/v1/analyses/" + old)).andExpect(status().isOk());
        assertThat(logs()).containsExactly("SUCCESS:1", "FAILED:0");

        aiAnswersNothingFound();
        start(body(resumeVersionId, true)).andExpect(status().isAccepted());
        assertThat(awaitFinished().path("status").asString()).isEqualTo("DONE");
    }

    @Test
    @DisplayName("답에 빠지거나 겹치거나 모르는 요건이 있으면 저장하지 않고 FAILED 다")
    void answerMustCoverEveryRequirementOnce() throws Exception {
        String nothing = item(0, "NOT_FOUND", null, null, null);
        for (String answer : List.of(
                answer(nothing, item(1, "NOT_FOUND", null, null, null)),
                answer(nothing, nothing, item(2, "NOT_FOUND", null, null, null)),
                answer(
                        nothing,
                        item(1, "NOT_FOUND", null, null, null),
                        item(2, "NOT_FOUND", null, null, null),
                        nothing))) {
            aiAnswers(prompt -> answer);
            start(body(resumeVersionId, true)).andExpect(status().isAccepted());
            assertThat(awaitFinished().path("status").asString()).isEqualTo("FAILED");
        }
        assertThat(analysisCount()).isZero();
    }

    @Test
    @DisplayName("바깥 객체 없이 항목 배열만 온 답도 저장한다")
    void savesBareItemArray() throws Exception {
        aiAnswers(prompt -> bareArray(
                item(0, "CONFIRMED", "결제 서버를 3년 운영", "RESUME", null),
                item(1, "NOT_FOUND", null, null, null),
                item(2, "NOT_FOUND", null, null, null)));
        start(body(resumeVersionId, false)).andExpect(status().isAccepted());

        JsonNode current = awaitFinished();
        assertThat(current.path("status").asString()).isEqualTo("DONE");
        perform(get("/api/v1/analyses/" + current.path("analysisId").asLong()))
                .andExpect(jsonPath("$.data.requiredMatchRate").value(50.0))
                .andExpect(jsonPath("$.data.items.length()").value(3))
                .andExpect(jsonPath("$.data.items[0].evidence.quote").value("결제 서버를 3년 운영"));
        assertThat(logs()).containsExactly("SUCCESS:1");
    }

    @Test
    @DisplayName("배열로 와도 요건이 빠지거나 모르는 번호가 있으면 버리고, 걸린 검사 이름만 로그에 남긴다")
    void rejectedBareArrayLogsCheckNameOnly(CapturedOutput output) throws Exception {
        String quoted = item(0, "CONFIRMED", "로그에 남으면 안 되는 문장", "RESUME", null);
        String second = item(1, "NOT_FOUND", null, null, null);
        String unknown =
                item(2, "NOT_FOUND", null, null, null).replace(String.valueOf(requirementIds.get(2)), "999999999");

        for (String answer : List.of(bareArray(quoted, second), bareArray(quoted, second, unknown))) {
            aiAnswers(prompt -> answer);
            start(body(resumeVersionId, true)).andExpect(status().isAccepted());
            assertThat(awaitFinished().path("status").asString()).isEqualTo("FAILED");
        }

        assertThat(analysisCount()).isZero();
        assertThat(output.getAll().lines().filter(line -> line.contains("AI 의 답을 버림")))
                .satisfiesExactly(
                        line -> assertThat(line).endsWith("종류=ANALYSIS, 공고=" + postingId + ", 검사=ITEM_COUNT"),
                        line -> assertThat(line).endsWith("종류=ANALYSIS, 공고=" + postingId + ", 검사=REQUIREMENT_IDS"));
        assertThat(output).doesNotContain("로그에 남으면 안 되는 문장", RESUME_TEXT);
    }

    @Test
    @DisplayName("문서에 없는 문장을 근거로 대면 CONFIRMED 를 NEEDS_CHECK 로 낮추고 그 문장은 남기지 않는다. 띄어쓰기 차이는 본다")
    void downgradesQuoteNotInDocument() throws Exception {
        aiAnswers(prompt -> answer(
                item(0, "CONFIRMED", "결제서버를  3년\n운영", "RESUME", null),
                item(1, "CONFIRMED", "AWS 를 5년 운영", "RESUME", null),
                item(2, "CONFIRMED", "결제 서버", "PORTFOLIO", null)));
        start(body(resumeVersionId, false)).andExpect(status().isAccepted());

        perform(get("/api/v1/analyses/" + awaitFinished().path("analysisId").asLong()))
                .andExpect(jsonPath("$.data.requiredMatchRate").value(50.0))
                .andExpect(jsonPath("$.data.items[0].result").value("CONFIRMED"))
                .andExpect(jsonPath("$.data.items[1].result").value("NEEDS_CHECK"))
                .andExpect(jsonPath("$.data.items[1].evidence").doesNotExist())
                .andExpect(jsonPath("$.data.items[2].result").value("NEEDS_CHECK"));
        assertThat(prompts.getFirst().instructions()).contains("지어내라고 권하지 않는다");
    }

    @Test
    @DisplayName("특수 공백, 폭 없는 글자, 풀린 한글은 문서와 AI 문장 어느 쪽에 있어도 같은 글로 보고, AI 문장은 그대로 남긴다")
    void findsQuoteDespiteInvisibleDifferences() throws Exception {
        String plain = "결제 서버를 3년 운영";
        String special = "결제\u00A0서버를\u202F3년\u3000운\u200B영\uFEFF";
        String decomposed = Normalizer.normalize(plain, Normalizer.Form.NFD);
        for (List<String> pair : List.of(
                List.of(special, plain),
                List.of(decomposed, plain),
                List.of(plain, special),
                List.of(plain, decomposed))) {
            Long versionId = version(userId, "RESUME", pair.get(0));
            aiAnswers(prompt -> answer(
                    item(0, "CONFIRMED", pair.get(1), "RESUME", null),
                    item(1, "NOT_FOUND", null, null, null),
                    item(2, "NOT_FOUND", null, null, null)));
            start(body(versionId, true)).andExpect(status().isAccepted());

            perform(get("/api/v1/analyses/" + awaitFinished().path("analysisId").asLong()))
                    .andExpect(jsonPath("$.data.items[0].result").value("CONFIRMED"))
                    .andExpect(jsonPath("$.data.items[0].evidence.quote").value(pair.get(1)));
        }
    }

    @Test
    @DisplayName("보이지 않는 글자뿐인 문장은 근거로 보지 않는다")
    void invisibleOnlyQuoteIsNotEvidence() throws Exception {
        aiAnswers(prompt -> answer(
                item(0, "CONFIRMED", "\u00A0\u200B", "RESUME", null),
                item(1, "NOT_FOUND", null, null, null),
                item(2, "NOT_FOUND", null, null, null)));
        start(body(resumeVersionId, false)).andExpect(status().isAccepted());

        perform(get("/api/v1/analyses/" + awaitFinished().path("analysisId").asLong()))
                .andExpect(jsonPath("$.data.items[0].result").value("NEEDS_CHECK"))
                .andExpect(jsonPath("$.data.items[0].evidence").doesNotExist());
    }

    @Test
    @DisplayName("AI 가 다른 순서로 답해도 결과는 공고 요건 순서다")
    void itemsFollowRequirementOrder() throws Exception {
        requirementIds.add(requirement("REQUIRED", "협업", 3));
        aiAnswers(prompt -> answer(
                item(3, "NOT_FOUND", null, null, null),
                item(2, "NOT_FOUND", null, null, null),
                item(1, "NOT_FOUND", null, null, null),
                item(0, "NOT_FOUND", null, null, null)));
        start(body(resumeVersionId, false)).andExpect(status().isAccepted());

        perform(get("/api/v1/analyses/" + awaitFinished().path("analysisId").asLong()))
                .andExpect(jsonPath("$.data.items[0].postingQuote").value("Java 3년 이상"))
                .andExpect(jsonPath("$.data.items[1].postingQuote").value("AWS 운영 경험"))
                .andExpect(jsonPath("$.data.items[2].postingQuote").value("협업"))
                .andExpect(jsonPath("$.data.items[3].postingQuote").value("Kafka 경험"));
    }

    @Test
    @DisplayName("일치율 75 는 GOOD, 50 아래는 NEEDS_WORK 다")
    void verdictBoundaries() throws Exception {
        requirementIds.add(requirement("REQUIRED", "협업", 3));
        requirementIds.add(requirement("REQUIRED", "문서화", 4));
        for (int confirmed : List.of(3, 1)) {
            aiAnswers(prompt -> answer(java.util.stream.IntStream.range(0, 5)
                    .mapToObj(i -> {
                        // 2번은 우대사항이라 일치율에 넣지 않는다
                        int order = List.of(0, 1, 3, 4).indexOf(i);
                        boolean found = order >= 0 && order < confirmed;
                        return found
                                ? item(i, "CONFIRMED", "결제 서버", "RESUME", null)
                                : item(i, "NOT_FOUND", null, null, null);
                    })
                    .toArray(String[]::new)));
            start(body(resumeVersionId, true)).andExpect(status().isAccepted());
            perform(get("/api/v1/analyses/" + awaitFinished().path("analysisId").asLong()))
                    .andExpect(jsonPath("$.data.requiredMatchRate").value(confirmed * 25.0))
                    .andExpect(jsonPath("$.data.verdict").value(confirmed == 3 ? "GOOD" : "NEEDS_WORK"));
        }
    }

    @Test
    @DisplayName("기다리는 사이에 공고 내용이 바뀌면 아무것도 저장하지 않고 FAILED 다")
    void changedDuringAnalysisFails() throws Exception {
        aiAnswers(prompt -> {
            jdbc.update("update job_postings set content_hash = ? where id = ?", "c".repeat(64), postingId);
            return answer(
                    item(0, "NOT_FOUND", null, null, null),
                    item(1, "NOT_FOUND", null, null, null),
                    item(2, "NOT_FOUND", null, null, null));
        });
        start(body(resumeVersionId, false)).andExpect(status().isAccepted());

        assertThat(awaitFinished().path("status").asString()).isEqualTo("FAILED");
        assertThat(analysisCount()).isZero();
        assertThat(logs()).containsExactly("FAILED:0");
    }

    @Test
    @DisplayName("서버가 강제로 꺼져 잠금만 사라지면, 부르기 전에 남긴 기록으로 FAILED 다")
    void lostLockWithStartedLogIsFailed() throws Exception {
        jdbc.update(
                "insert into ai_call_logs (user_id, call_type, posting_id, result, counted, error_code,"
                        + " started_at, finished_at) values (?, 'ANALYSIS', ?, 'FAILED', false, 'IN_PROGRESS',"
                        + " now(6), now(6))",
                userId,
                postingId);

        JsonNode current = current();

        assertThat(current.path("status").asString()).isEqualTo("FAILED");
        assertThat(current.path("postingId").asLong()).isEqualTo(postingId);
    }

    @Test
    @DisplayName("퍼센트는 시간이 지날수록 줄지 않고 끝나기 전에는 95 를 넘지 않으며, 끝나면 100, 실패면 null 이다")
    void progressFollowsElapsedTime() throws Exception {
        LocalDateTime now = LocalDateTime.now(ZoneId.of("Asia/Seoul"));
        int before = -1;
        for (int seconds : List.of(0, 15, 30, 60, 600)) {
            redis.opsForValue().set("lock:analysis:" + userId, "t|" + postingId + "|" + now.minusSeconds(seconds));
            int percent = current().path("progressPercent").asInt(-1);
            assertThat(percent).isGreaterThanOrEqualTo(before).isBetween(0, 95);
            before = percent;
        }
        assertThat(before).isEqualTo(95);
        redis.delete("lock:analysis:" + userId);

        aiAnswersNothingFound();
        start(body(resumeVersionId, false)).andExpect(status().isAccepted());
        assertThat(awaitFinished().path("progressPercent").asInt()).isEqualTo(100);

        aiAnswers(prompt -> {
            throw new AiCallException(AiFailure.TIMEOUT);
        });
        start(body(resumeVersionId, true)).andExpect(status().isAccepted());
        assertThat(awaitFinished().path("progressPercent").isNull()).isTrue();
    }

    @Test
    @DisplayName("저장이 중간에 실패하면 결과, 항목, 문서가 하나도 남지 않고 호출은 실패로 남는다")
    void saveFailureLeavesNoRows() throws Exception {
        aiAnswers(prompt -> {
            jdbc.update("delete from posting_requirements where posting_id = ? and kind = 'PREFERRED'", postingId);
            return answer(
                    item(0, "NOT_FOUND", null, null, null),
                    item(1, "NOT_FOUND", null, null, null),
                    item(2, "NOT_FOUND", null, null, null));
        });
        start(body(resumeVersionId, false)).andExpect(status().isAccepted());

        assertThat(awaitFinished().path("status").asString()).isEqualTo("FAILED");
        assertThat(analysisCount()).isZero();
        assertThat(logs()).containsExactly("FAILED:0");
    }

    @Test
    @DisplayName("다시 쓴 수, 분석 불가 수(이유별), 막힌 요청 수(이유별)를 센다")
    void countsReusedUnavailableBlocked() throws Exception {
        aiAnswersNothingFound();
        start(body(resumeVersionId, false));
        awaitFinished();
        double reused = count("ai.analysis.reused");
        double limit = count("ai.analysis.blocked", "reason", "DAILY_LIMIT");
        double cap = count("ai.analysis.blocked", "reason", "DAILY_CALL_CAP");
        double inProgress = count("ai.analysis.blocked", "reason", "IN_PROGRESS");
        double unreadable = count("ai.analysis.unavailable", "reason", "TEXT_NOT_EXTRACTED");

        start(body(resumeVersionId, false)).andExpect(status().isOk());
        insertLogs("ANALYSIS", "SUCCESS", true, 5);
        start(body(resumeVersionId, true));
        insertLogs("BASE_REVIEW", "FAILED", false, 20);
        jdbc.update("delete from ai_call_logs where user_id = ? and call_type = 'ANALYSIS'", userId);
        start(body(resumeVersionId, true));
        redis.opsForValue().set("lock:analysis:" + userId, "t|" + postingId + "|2026-12-25T10:00:00");
        start(body(resumeVersionId, true));
        redis.delete("lock:analysis:" + userId);
        start(body(version(userId, "RESUME", null), false));

        assertThat(count("ai.analysis.reused")).isEqualTo(reused + 1);
        assertThat(count("ai.analysis.blocked", "reason", "DAILY_LIMIT")).isEqualTo(limit + 1);
        assertThat(count("ai.analysis.blocked", "reason", "DAILY_CALL_CAP")).isEqualTo(cap + 1);
        assertThat(count("ai.analysis.blocked", "reason", "IN_PROGRESS")).isEqualTo(inProgress + 1);
        assertThat(count("ai.analysis.unavailable", "reason", "TEXT_NOT_EXTRACTED"))
                .isEqualTo(unreadable + 1);
    }

    @Test
    @DisplayName("서버를 끄면 돌던 분석을 실패로 남기고 잠금을 푼다")
    @DirtiesContext(methodMode = DirtiesContext.MethodMode.AFTER_METHOD)
    void shutdownRecordsFailureAndReleasesLock() throws Exception {
        CountDownLatch asked = new CountDownLatch(1);
        aiAnswers(prompt -> {
            asked.countDown();
            await(new CountDownLatch(1));
            return answer();
        });
        start(body(resumeVersionId, false)).andExpect(status().isAccepted());
        await(asked);

        ReflectionTestUtils.invokeMethod(requestService, "shutdown");

        assertThat(redis.hasKey("lock:analysis:" + userId)).isFalse();
        assertThat(logs()).containsExactly("FAILED:0");
    }

    private double count(String name, String... tags) {
        Counter counter = meterRegistry.find(name).tags(tags).counter();
        return counter == null ? -1 : counter.count();
    }

    @Test
    @DisplayName("잠금을 잡았는데 답이 늦어 실패하면 잠금을 풀어, 아무도 안 돌리는 분석이 남지 않는다")
    void releasesLockWhenAcquireTimesOut() throws Exception {
        doAnswer(call -> {
                    call.callRealMethod();
                    throw new QueryTimeoutException("늦은 답");
                })
                .when(lockRepository)
                .acquire(any(), any());

        start(body(resumeVersionId, false)).andExpect(status().isInternalServerError());

        assertThat(redis.hasKey("lock:analysis:" + userId)).isFalse();
    }

    @Test
    @DisplayName("기다리는 사이에 파일이 지워지면 결과는 저장하고 문서는 이름만 남긴다")
    void keepsOnlyLabelWhenFileDeletedDuringAnalysis() throws Exception {
        Long fileId = fixture.fileIdOf(resumeVersionId);
        aiAnswers(prompt -> {
            jdbc.update(
                    "delete from documents where id in (select document_id from document_versions where id = ?)",
                    resumeVersionId);
            jdbc.update("delete from stored_files where id = ?", fileId);
            return answer(
                    item(0, "NOT_FOUND", null, null, null),
                    item(1, "NOT_FOUND", null, null, null),
                    item(2, "NOT_FOUND", null, null, null));
        });
        start(body(resumeVersionId, false)).andExpect(status().isAccepted());

        JsonNode current = awaitFinished();
        assertThat(current.path("status").asString()).isEqualTo("DONE");
        perform(get("/api/v1/analyses/" + current.path("analysisId").asLong()))
                .andExpect(jsonPath("$.data.documents[0].label").value("이력서 v1"))
                .andExpect(jsonPath("$.data.documents[0].fileAvailable").value(false));
    }

    @Test
    @DisplayName("접수한 뒤에 검토가 마지막 자리를 쓰면, 이전 결과가 있든 없든 FAILED 이고 횟수에 넣지 않는다")
    void rejectedAfterAcceptedIsFailed() throws Exception {
        aiAnswersNothingFound();
        // 접수 전 확인을 통과한 바로 뒤에 검토가 20번째 자리를 쓴다
        doAnswer(call -> {
                    call.callRealMethod();
                    // 확인은 읽기 전용 트랜잭션 안이라 다른 연결에서 넣는다
                    CompletableFuture.runAsync(() -> insertLogs("BASE_REVIEW", "SUCCESS", false, 20 - logs().size()))
                            .join();
                    return null;
                })
                .when(aiUsageService)
                .checkAvailable(AiCallType.ANALYSIS, userId);

        start(body(resumeVersionId, false)).andExpect(status().isAccepted());
        JsonNode first = awaitFinished();
        assertThat(first.path("status").asString()).isEqualTo("FAILED");
        assertThat(first.path("postingId").asLong()).isEqualTo(postingId);

        jdbc.update("delete from ai_call_logs where user_id = ?", userId);
        reset(aiUsageService);
        start(body(resumeVersionId, false)).andExpect(status().isAccepted());
        assertThat(awaitFinished().path("status").asString()).isEqualTo("DONE");
        doAnswer(call -> {
                    call.callRealMethod();
                    // 확인은 읽기 전용 트랜잭션 안이라 다른 연결에서 넣는다
                    CompletableFuture.runAsync(() -> insertLogs("BASE_REVIEW", "SUCCESS", false, 20 - logs().size()))
                            .join();
                    return null;
                })
                .when(aiUsageService)
                .checkAvailable(AiCallType.ANALYSIS, userId);
        start(body(resumeVersionId, true)).andExpect(status().isAccepted());
        assertThat(awaitFinished().path("status").asString()).isEqualTo("FAILED");

        assertThat(prompts).hasSize(1);
        assertThat(jdbc.queryForObject(
                        "select count(*) from ai_call_logs where user_id = ? and call_type = 'ANALYSIS' and counted",
                        Integer.class,
                        userId))
                .isEqualTo(1);
    }

    @Test
    @DisplayName("기다리는 사이에 잠금이 만료되고 다른 분석이 잡았으면 저장하지 않고 횟수에 넣지 않는다")
    void doesNotSaveAfterLockIsLost() throws Exception {
        String key = "lock:analysis:" + userId;
        aiAnswers(prompt -> {
            redis.opsForValue().set(key, "other|" + postingId + "|" + LocalDateTime.now(ZoneId.of("Asia/Seoul")));
            return answer(
                    item(0, "NOT_FOUND", null, null, null),
                    item(1, "NOT_FOUND", null, null, null),
                    item(2, "NOT_FOUND", null, null, null));
        });
        start(body(resumeVersionId, false)).andExpect(status().isAccepted());

        awaitLogs("FAILED:0");
        assertThat(analysisCount()).isZero();
        assertThat(redis.opsForValue().get(key)).startsWith("other|");
        redis.delete(key);
    }

    private void awaitLogs(String expected) throws InterruptedException {
        for (int tries = 0;
                tries < 200 && !logs().equals(List.of(expected)) && !logs().contains("SUCCESS:1");
                tries++) {
            Thread.sleep(50);
        }
        assertThat(logs()).containsExactly(expected);
    }

    @Test
    @DisplayName("고른 문서에 source 나 versionId 가 없으면 400 이다")
    void selectionNeedsSourceAndVersionId() throws Exception {
        for (String selection : List.of("{\"versionId\": 1}", "{\"source\": \"DOCUMENT_VERSION\"}")) {
            start("{\"postingId\": %d, \"documents\": {\"RESUME\": %s}}".formatted(postingId, selection))
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.error.code").value("VALIDATION_FAILED"));
        }
    }

    @Test
    @DisplayName("분석 불가를 저장하기 전에 공고 내용이 바뀌면 이전 이유를 저장하지 않는다")
    void changedBeforeUnavailableSaveStoresNothing() throws Exception {
        jdbc.update("update job_postings set requirement_status = 'FAILED' where id = ?", postingId);
        doAnswer(call -> {
                    Object acquired = call.callRealMethod();
                    jdbc.update("update job_postings set content_hash = ? where id = ?", "d".repeat(64), postingId);
                    return acquired;
                })
                .when(lockRepository)
                .acquire(any(), any());

        start(body(resumeVersionId, false)).andExpect(status().isInternalServerError());

        assertThat(analysisCount()).isZero();
        assertThat(current().isNull()).isTrue();
    }

    @Test
    @DisplayName("거절을 적기 전에 잠금을 잃었으면 실패 기록을 남기지 않는다")
    void lostLockLeavesNoRejection() throws Exception {
        String key = "lock:analysis:" + userId;
        CountDownLatch released = new CountDownLatch(1);
        // 접수 전 확인을 통과한 바로 뒤에 검토가 마지막 자리를 쓰고, 잠금은 다른 분석이 잡는다
        doAnswer(call -> {
                    call.callRealMethod();
                    CompletableFuture.runAsync(() -> insertLogs("BASE_REVIEW", "SUCCESS", false, 20))
                            .join();
                    redis.opsForValue()
                            .set(key, "other|" + postingId + "|" + LocalDateTime.now(ZoneId.of("Asia/Seoul")));
                    return null;
                })
                .when(aiUsageService)
                .checkAvailable(AiCallType.ANALYSIS, userId);
        doAnswer(call -> {
                    call.callRealMethod();
                    released.countDown();
                    return null;
                })
                .when(lockRepository)
                .release(any(), any());

        start(body(resumeVersionId, false)).andExpect(status().isAccepted());
        await(released);

        assertThat(jdbc.queryForObject(
                        "select count(*) from ai_call_logs where user_id = ? and call_type = 'ANALYSIS'",
                        Integer.class,
                        userId))
                .isZero();
        redis.delete(key);
    }

    @Test
    @DisplayName("분석 불가를 저장하기 전에 공고가 바뀌어 요건을 다시 정리 중이면 409 로 알리고 저장하지 않는다")
    void changedAndReorganizingBeforeUnavailableSaveIs409() throws Exception {
        jdbc.update("update job_postings set requirement_status = 'FAILED' where id = ?", postingId);
        doAnswer(call -> {
                    Object acquired = call.callRealMethod();
                    jdbc.update(
                            "update job_postings set content_hash = ?, requirement_status = 'PENDING' where id = ?",
                            "e".repeat(64),
                            postingId);
                    return acquired;
                })
                .when(lockRepository)
                .acquire(any(), any());

        start(body(resumeVersionId, false))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.error.code").value("REQUIREMENTS_NOT_READY"));

        assertThat(analysisCount()).isZero();
        assertThat(redis.hasKey("lock:analysis:" + userId)).isFalse();
    }

    private int analysisCount() {
        return jdbc.queryForObject("select count(*) from tailored_analyses where user_id = ?", Integer.class, userId);
    }

    private void aiAnswersNothingFound() {
        aiAnswers(prompt -> answer(
                item(0, "NOT_FOUND", null, null, null),
                item(1, "NOT_FOUND", null, null, null),
                item(2, "NOT_FOUND", null, null, null)));
    }

    private Long user() {
        Long id = fixture.createUser();
        jdbc.update("update users set ai_consent_at = now() where id = ?", id);
        return id;
    }

    private Long requirement(String kind, String content, int order) {
        return fixture.insert(
                "insert into posting_requirements (posting_id, kind, content, sort_order) values (?, ?, ?, ?)",
                postingId,
                kind,
                content,
                order);
    }

    private Long version(Long owner, String docType, String text) {
        return fixture.addVersion(fixture.addDocument(owner, docType, "문서-" + UUID.randomUUID()), 1, null, text);
    }

    private void aiAnswers(Function<AiPrompt, String> answer) {
        // when(...) 은 앞에 정한 실패를 실행해 버려서 doAnswer 로 정한다
        doAnswer(call -> {
                    AiPrompt prompt = call.getArgument(0);
                    prompts.add(prompt);
                    return new AiReply(answer.apply(prompt), "test-model", 100, 20);
                })
                .when(aiClient)
                .ask(any());
    }

    private String item(int requirement, String result, String quote, String docType, String suggestion) {
        return objectMapper.writeValueAsString(Map.of(
                "requirementId", requirementIds.get(requirement),
                "result", result,
                "documentQuote", quote == null ? "" : quote,
                "evidenceDocType", docType == null ? "" : docType,
                "suggestion", suggestion == null ? "" : suggestion,
                "suggestDocType", suggestion == null ? "" : "RESUME"));
    }

    private static String answer(String... items) {
        return "{\"items\":[" + String.join(",", items) + "]}";
    }

    private static String bareArray(String... items) {
        return "[" + String.join(",", items) + "]";
    }

    private String body(Long versionId, boolean forceNew) {
        return """
                {"postingId": %d, "forceNew": %s,
                 "documents": {"RESUME": {"source": "DOCUMENT_VERSION", "versionId": %d}, "PORTFOLIO": null}}
                """.formatted(postingId, forceNew, versionId);
    }

    private ResultActions start(String body) throws Exception {
        return perform(
                post("/api/v1/analyses").contentType(MediaType.APPLICATION_JSON).content(body));
    }

    private JsonNode current() throws Exception {
        return objectMapper
                .readTree(perform(get("/api/v1/analyses/current"))
                        .andReturn()
                        .getResponse()
                        .getContentAsString(StandardCharsets.UTF_8))
                .path("data");
    }

    private JsonNode awaitFinished() throws Exception {
        for (int tries = 0; tries < 200; tries++) {
            JsonNode current = current();
            if (!"PENDING".equals(current.path("status").asString(""))) {
                return current;
            }
            Thread.sleep(50);
        }
        throw new AssertionError("분석이 끝나지 않았습니다.");
    }

    private List<String> logs() {
        return jdbc.queryForList(
                "select concat(result, ':', counted) from ai_call_logs where user_id = ? order by id",
                String.class,
                userId);
    }

    private ResultActions perform(MockHttpServletRequestBuilder request) throws Exception {
        return mockMvc.perform(request.with(
                authentication(new UsernamePasswordAuthenticationToken(new LoginUser(userId), null, List.of()))));
    }
}
