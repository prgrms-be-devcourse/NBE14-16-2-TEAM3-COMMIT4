package com.back.domain.application.controller;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.back.domain.ai.client.AiClient;
import com.back.domain.ai.client.AiReply;
import com.back.domain.document.repository.ReviewLockRepository;
import com.back.domain.document.repository.ReviewLockRepository.ReviewLock;
import com.back.domain.document.support.DocumentFixture;
import com.back.domain.document.support.TestFiles;
import com.back.global.security.LoginUser;
import com.back.support.IntegrationTest;
import com.back.support.ScriptedAiClient;
import com.jayway.jsonpath.JsonPath;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.data.redis.RedisConnectionFailureException;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.AbstractMockHttpServletRequestBuilder;

/**
 * 공고 안 버전을 베이스에 반영한다. 진짜 AI 대신 늘 빈 결과를 주는 가짜를 쓴다.
 *
 * <p>뒤에서 도는 검토가 끝났는지는 잠금을 푸는 순간의 신호로 안다. 정해진 시간만큼 기다리지 않는다.
 */
@IntegrationTest
@AutoConfigureMockMvc
@Import(ApplicationApplyToBaseTest.FakeAiConfig.class)
class ApplicationApplyToBaseTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private JdbcTemplate jdbc;

    @MockitoSpyBean
    private ReviewLockRepository locks;

    private final Map<Long, Semaphore> released = new ConcurrentHashMap<>();
    private final Set<Long> running = ConcurrentHashMap.newKeySet();
    private DocumentFixture fixture;
    private Long userId;
    private Long documentId;
    private Long originalVersionId;
    private Long applicationId;

    @BeforeEach
    void setUp(@Value("${app.storage.path}") String folder) throws Exception {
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
        originalVersionId = fixture.addVersion(documentId, 1, null, "이력서 본문");
        jdbc.update("update documents set last_version_no = 1 where id = ?", documentId);
        applicationId = fixture.addApplication(userId, "회사", "공고", "PREPARING");
        fixture.attach(applicationId, "RESUME", originalVersionId);
    }

    @AfterEach
    void tearDown() throws Exception {
        for (Long versionId : List.copyOf(running)) {
            awaitReview(versionId);
        }
        jdbc.update("delete from ai_call_logs where user_id = ?", userId);
        fixture.clean();
    }

    @Test
    @DisplayName("원래 문서에 다음 번호의 버전이 생기고, 202 와 함께 AI 검토를 시작한다")
    void addsNextVersion() throws Exception {
        Long postingVersionId = postingVersion("resume_toss.pdf", TestFiles.pdf());

        String response = body(apply(postingVersionId).andExpect(status().isAccepted()));

        assertThat(JsonPath.<Integer>read(response, "$.data.documentId")).isEqualTo(documentId.intValue());
        assertThat(JsonPath.<Integer>read(response, "$.data.newVersion.versionNo"))
                .isEqualTo(2);
        assertThat(JsonPath.<String>read(response, "$.data.status")).isEqualTo("PROCESSING");
        assertThat(JsonPath.<String>read(response, "$.data.reviewSkippedReason"))
                .isNull();
        detail().andExpect(jsonPath("$.data.versions[0].id").value(newVersionId(response)))
                .andExpect(jsonPath("$.data.versions[0].versionNo").value(2))
                .andExpect(jsonPath("$.data.versions[0].memo").value((Object) null))
                .andExpect(jsonPath("$.data.versions.length()").value(2));
    }

    @Test
    @DisplayName("파일을 복사하지 않아 쓰는 용량이 늘지 않고, 새 버전에서 같은 파일을 받는다")
    void sharesFile() throws Exception {
        byte[] uploaded = TestFiles.docx();
        Long postingVersionId = postingVersion("이력서 최종.docx", uploaded);
        int usedBytes = usedBytes();

        String response = body(apply(postingVersionId).andExpect(status().isAccepted()));

        assertThat(usedBytes()).isEqualTo(usedBytes);
        perform(get("/api/v1/document-versions/{id}/file", newVersionId(response)))
                .andExpect(status().isOk())
                .andExpect(content().bytes(uploaded));
    }

    @Test
    @DisplayName("검토가 끝나도 베이스는 그대로이고, 새 버전의 결과를 확인해 베이스로 정하면 바뀐다")
    void keepsBaseUntilUserSaves() throws Exception {
        fixture.addReview(originalVersionId, "MANUAL");
        fixture.setBase(userId, "RESUME", originalVersionId);
        Long postingVersionId = postingVersion("resume_toss.pdf", TestFiles.pdf());

        Long added = newVersionId(body(apply(postingVersionId).andExpect(status().isAccepted())))
                .longValue();
        awaitReview(added);

        perform(get("/api/v1/document-versions/{id}/review", added))
                .andExpect(jsonPath("$.data.status").value("DONE"))
                .andExpect(jsonPath("$.data.method").value("AI"))
                .andExpect(jsonPath("$.data.isBase").value(false));
        perform(get("/api/v1/base-documents"))
                .andExpect(jsonPath("$.data.RESUME.versionId").value(originalVersionId));

        perform(put("/api/v1/base-documents/RESUME")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"documentVersionId\": %d}".formatted(added)))
                .andExpect(status().isOk());

        perform(get("/api/v1/base-documents"))
                .andExpect(jsonPath("$.data.RESUME.versionId").value(added))
                .andExpect(jsonPath("$.data.RESUME.versionNo").value(2));
    }

    @Test
    @DisplayName("동의 전이거나, 글자를 뽑지 못했거나, 횟수가 찼으면 버전만 더하고 status 는 null 이며 까닭을 준다")
    void addsVersionWithoutReview() throws Exception {
        Long postingVersionId = postingVersion("resume_toss.pdf", TestFiles.pdf());

        expectSkipped(postingVersion("scan.pdf", TestFiles.blankPdf()), "TEXT_NOT_EXTRACTED");

        jdbc.update("update users set ai_consent_at = null where id = ?", userId);
        expectSkipped(postingVersionId, "AI_CONSENT_REQUIRED");
        jdbc.update("update users set ai_consent_at = now(6) where id = ?", userId);

        // 그 종류의 베이스가 없으면 하루 3번에 걸리지 않는다
        fixture.addReview(originalVersionId, "MANUAL");
        fixture.setBase(userId, "RESUME", originalVersionId);
        for (int i = 0; i < 3; i++) {
            addLog("SUCCESS", true);
        }
        expectSkipped(postingVersionId, "DAILY_LIMIT_EXCEEDED");

        jdbc.update("delete from ai_call_logs where user_id = ?", userId);
        for (int i = 0; i < 20; i++) {
            addLog("FAILED", false);
        }
        expectSkipped(postingVersionId, "DAILY_AI_CALL_LIMIT_EXCEEDED");

        detail().andExpect(jsonPath("$.data.versions.length()").value(5));
    }

    @Test
    @DisplayName("Redis 가 끊겨도 버전은 남고, 까닭은 INTERNAL_ERROR 다")
    void keepsVersionWithoutRedis() throws Exception {
        Long postingVersionId = postingVersion("resume_toss.pdf", TestFiles.pdf());
        doThrow(new RedisConnectionFailureException("끊김")).when(locks).acquire(any());

        String response = body(apply(postingVersionId).andExpect(status().isAccepted()));

        assertThat(JsonPath.<String>read(response, "$.data.status")).isNull();
        assertThat(JsonPath.<String>read(response, "$.data.reviewSkippedReason"))
                .isEqualTo("INTERNAL_ERROR");
        detail().andExpect(jsonPath("$.data.versions[0].id").value(newVersionId(response)));
    }

    @Test
    @DisplayName("없는 버전과 다른 사용자의 버전은 404 이고 아무 버전도 생기지 않는다")
    void notFound() throws Exception {
        Long postingVersionId = postingVersion("resume_toss.pdf", TestFiles.pdf());
        Long owner = userId;

        userId = fixture.createUser();
        jdbc.update("update users set ai_consent_at = now(6) where id = ?", userId);
        for (long versionId : List.of(postingVersionId, 999_999_999L)) {
            apply(versionId)
                    .andExpect(status().isNotFound())
                    .andExpect(jsonPath("$.error.code").value("NOT_FOUND"));
        }
        assertThat(fixture.count("documents")).isEqualTo(1);

        userId = owner;
        detail().andExpect(jsonPath("$.data.versions.length()").value(1));
    }

    @ParameterizedTest
    @ValueSource(strings = {"APPLIED", "DOC_PASSED", "INTERVIEW", "FINAL_PASSED", "REJECTED"})
    @DisplayName("준비 중이 아닌 지원의 공고 안 버전도 반영한다")
    void appliesWhateverStatus(String applicationStatus) throws Exception {
        Long postingVersionId = postingVersion("resume_toss.pdf", TestFiles.pdf());
        jdbc.update("update applications set status = ? where id = ?", applicationStatus, applicationId);

        apply(postingVersionId)
                .andExpect(status().isAccepted())
                .andExpect(jsonPath("$.data.newVersion.versionNo").value(2));
    }

    @Test
    @DisplayName("같은 버전을 두 번 반영하면 버전이 두 개 생기고, 둘 다 같은 파일을 쓴다")
    void appliesTwice() throws Exception {
        byte[] uploaded = TestFiles.docx();
        Long postingVersionId = postingVersion("이력서.docx", uploaded);
        int usedBytes = usedBytes();

        Integer first = newVersionId(body(apply(postingVersionId).andExpect(status().isAccepted())));
        Integer second = newVersionId(body(apply(postingVersionId).andExpect(status().isAccepted())));

        detail().andExpect(jsonPath("$.data.versions[0].id").value(second))
                .andExpect(jsonPath("$.data.versions[0].versionNo").value(3))
                .andExpect(jsonPath("$.data.versions[1].id").value(first))
                .andExpect(jsonPath("$.data.versions[1].versionNo").value(2));
        for (Integer versionId : List.of(first, second)) {
            perform(get("/api/v1/document-versions/{id}/file", versionId))
                    .andExpect(content().bytes(uploaded));
        }
        assertThat(usedBytes()).isEqualTo(usedBytes);
    }

    @Test
    @DisplayName("동시에 반영해도 모두 성공하고 버전 번호가 겹치지 않는다")
    void concurrent() throws Exception {
        Long postingVersionId = postingVersion("resume_toss.pdf", TestFiles.pdf());
        int requests = 8;
        CyclicBarrier together = new CyclicBarrier(requests);

        List<Integer> versionNos = new ArrayList<>();
        try (ExecutorService executor = Executors.newFixedThreadPool(requests)) {
            List<Future<String>> responses = new ArrayList<>();
            for (int i = 0; i < requests; i++) {
                responses.add(executor.submit(() -> {
                    together.await(10, TimeUnit.SECONDS);
                    return body(apply(postingVersionId).andExpect(status().isAccepted()));
                }));
            }
            for (Future<String> response : responses) {
                versionNos.add(JsonPath.read(response.get(30, TimeUnit.SECONDS), "$.data.newVersion.versionNo"));
            }
        }

        assertThat(versionNos).containsExactlyInAnyOrder(2, 3, 4, 5, 6, 7, 8, 9);
        detail().andExpect(jsonPath("$.data.versions.length()").value(9));
    }

    /** 지원에 새 파일을 올려 만든 공고 안 버전. */
    private Long postingVersion(String fileName, byte[] content) throws Exception {
        MockMultipartFile file = new MockMultipartFile("file", fileName, null, content);
        String response = body(perform(multipart("/api/v1/applications/{id}/documents/RESUME/versions", applicationId)
                        .file(file))
                .andExpect(status().isCreated()));
        return JsonPath.<Integer>read(response, "$.data.id").longValue();
    }

    /** 검토가 시작됐으면 tearDown 이 끝날 때까지 기다리게 적어 둔다. */
    private ResultActions apply(Long versionId) throws Exception {
        ResultActions result = perform(post("/api/v1/application-document-versions/{id}/apply-to-base", versionId));
        if (result.andReturn().getResponse().getStatus() == 202
                && "PROCESSING".equals(JsonPath.<String>read(body(result), "$.data.status"))) {
            running.add(newVersionId(body(result)).longValue());
        }
        return result;
    }

    private void awaitReview(Long versionId) throws InterruptedException {
        assertThat(releasedOf(versionId).tryAcquire(30, TimeUnit.SECONDS)).isTrue();
        running.remove(versionId);
    }

    private Semaphore releasedOf(Long versionId) {
        return released.computeIfAbsent(versionId, id -> new Semaphore(0));
    }

    private int usedBytes() throws Exception {
        return JsonPath.read(
                body(perform(get("/api/v1/documents/storage")).andExpect(status().isOk())), "$.data.usedBytes");
    }

    private void expectSkipped(Long postingVersionId, String reason) throws Exception {
        String response = body(apply(postingVersionId).andExpect(status().isAccepted()));

        assertThat(JsonPath.<String>read(response, "$.data.status")).isNull();
        assertThat(JsonPath.<String>read(response, "$.data.reviewSkippedReason"))
                .isEqualTo(reason);
        perform(get("/api/v1/document-versions/{id}/review", newVersionId(response)))
                .andExpect(status().isNotFound());
    }

    private void addLog(String result, boolean counted) {
        jdbc.update(
                "insert into ai_call_logs (user_id, call_type, result, counted, started_at, finished_at)"
                        + " values (?, 'BASE_REVIEW', ?, ?, now(6), now(6))",
                userId,
                result,
                counted);
    }

    private ResultActions detail() throws Exception {
        return perform(get("/api/v1/documents/{id}", documentId)).andExpect(status().isOk());
    }

    private ResultActions perform(AbstractMockHttpServletRequestBuilder<?> request) throws Exception {
        return mockMvc.perform(request.with(authentication(
                UsernamePasswordAuthenticationToken.authenticated(new LoginUser(userId), null, List.of()))));
    }

    private static Integer newVersionId(String response) {
        return JsonPath.read(response, "$.data.newVersion.id");
    }

    private static String body(ResultActions result) throws Exception {
        return result.andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
    }

    @TestConfiguration
    static class FakeAiConfig {

        @Bean
        @Primary
        AiClient fakeAi() {
            String empty = """
                    {"jobCategories": [], "careerYears": null, "education": null, "skills": [], "regions": [],
                     "experiences": [], "talentTags": []}
                    """;
            return prompt -> new AiReply(
                    empty, ScriptedAiClient.MODEL, ScriptedAiClient.INPUT_TOKENS, ScriptedAiClient.OUTPUT_TOKENS);
        }
    }
}
