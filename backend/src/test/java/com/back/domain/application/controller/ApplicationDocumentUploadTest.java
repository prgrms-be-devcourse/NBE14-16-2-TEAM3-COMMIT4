package com.back.domain.application.controller;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.startsWith;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.back.domain.document.support.DocumentFixture;
import com.back.domain.document.support.TestFiles;
import com.back.global.security.LoginUser;
import com.back.support.IntegrationTest;
import com.jayway.jsonpath.JsonPath;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Callable;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.AbstractMockHttpServletRequestBuilder;
import org.springframework.transaction.support.TransactionTemplate;

@IntegrationTest
@AutoConfigureMockMvc
class ApplicationDocumentUploadTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private TransactionTemplate transactionTemplate;

    private DocumentFixture fixture;
    private Long userId;

    @BeforeEach
    void setUp(@Value("${app.storage.path}") String folder) throws Exception {
        fixture = new DocumentFixture(jdbc, folder);
        userId = fixture.createUser();
    }

    @AfterEach
    void tearDown() throws Exception {
        fixture.clean();
    }

    @Test
    @DisplayName("공고 안 버전은 처음 올린 파일이 v2 이고, 다음은 v3 이다")
    void uploadVersion() throws Exception {
        Long applicationId = application("PREPARING");
        fixture.attach(applicationId, "RESUME", version("RESUME", "이력서"));

        uploadVersion(applicationId, "RESUME", file("resume_toss.pdf"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.data.id").isNumber())
                .andExpect(jsonPath("$.data.versionNo").value(2))
                .andExpect(jsonPath("$.data.fileName").value("resume_toss.pdf"));
        uploadVersion(applicationId, "RESUME", file("resume_toss_2.pdf"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.data.versionNo").value(3));
    }

    @Test
    @DisplayName("붙인 문서가 지금 베이스 문서일 때만 askApplyToBase 가 true 다. 베이스가 그 문서의 다른 버전이어도 true 다")
    void askApplyToBase() throws Exception {
        Long applicationId = application("PREPARING");
        Long resumeId = fixture.addDocument(userId, "RESUME", "베이스 이력서");
        fixture.attach(applicationId, "RESUME", fixture.addVersion(resumeId, 1, null, null));
        fixture.setBase(userId, "RESUME", fixture.addVersion(resumeId, 2, null, null));
        fixture.attach(applicationId, "PORTFOLIO", version("PORTFOLIO", "베이스 아닌 포트폴리오"));
        fixture.setBase(userId, "PORTFOLIO", version("PORTFOLIO", "베이스 포트폴리오"));

        uploadVersion(applicationId, "RESUME", file("resume.pdf"))
                .andExpect(jsonPath("$.data.askApplyToBase").value(true));
        uploadVersion(applicationId, "PORTFOLIO", file("portfolio.pdf"))
                .andExpect(jsonPath("$.data.askApplyToBase").value(false));
    }

    @Test
    @DisplayName("문서를 바꾼 뒤 올리면 다시 v2 부터다")
    void uploadVersionAfterReplace() throws Exception {
        Long applicationId = application("PREPARING");
        fixture.attach(applicationId, "RESUME", version("RESUME", "예전 이력서"));
        uploadVersion(applicationId, "RESUME", file("a.pdf")).andExpect(status().isCreated());
        uploadVersion(applicationId, "RESUME", file("b.pdf")).andExpect(status().isCreated());
        Long newVersionId = version("RESUME", "새 이력서");

        attach(applicationId, newVersionId).andExpect(status().isOk());

        uploadVersion(applicationId, "RESUME", file("c.pdf"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.data.versionNo").value(2));
    }

    @Test
    @DisplayName("이미 붙은 버전을 다시 붙이면 공고 안 버전을 지우지 않고, 최신 순으로 돌려준다")
    void attachSameVersion() throws Exception {
        Long applicationId = application("PREPARING");
        Long versionId = version("RESUME", "이력서");
        attach(applicationId, versionId).andExpect(status().isOk());
        Integer v2 = JsonPath.read(body(uploadVersion(applicationId, "RESUME", file("a.pdf"))), "$.data.id");
        Integer v3 = JsonPath.read(body(uploadVersion(applicationId, "RESUME", file("b.pdf"))), "$.data.id");

        String response = body(attach(applicationId, versionId)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.sourceVersion.id").value(versionId)));

        assertThat(JsonPath.<List<Object>>read(response, "$.data.versions[*]['id', 'versionNo', 'fileName']"))
                .isEqualTo(List.of(
                        Map.of("id", v3, "versionNo", 3, "fileName", "b.pdf"),
                        Map.of("id", v2, "versionNo", 2, "fileName", "a.pdf")));
        assertThat(OffsetDateTime.parse(JsonPath.read(response, "$.data.versions[0].uploadedAt")))
                .isCloseTo(OffsetDateTime.now(ZoneOffset.ofHours(9)), within(1, ChronoUnit.MINUTES));
        perform(get("/api/v1/application-document-versions/{id}/file", v2)).andExpect(status().isOk());
        uploadVersion(applicationId, "RESUME", file("c.pdf"))
                .andExpect(jsonPath("$.data.versionNo").value(4));
    }

    @Test
    @DisplayName("그 종류의 문서가 붙어 있지 않으면 404 이고 파일도 남지 않는다")
    void uploadVersionToEmptySlot() throws Exception {
        Long applicationId = application("PREPARING");
        fixture.attach(applicationId, "PORTFOLIO", version("PORTFOLIO", "포트폴리오"));
        int filesBefore = fixture.count("stored_files");

        uploadVersion(applicationId, "RESUME", file("resume.pdf"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.error.code").value("NOT_FOUND"));

        assertThat(fixture.files()).isEmpty();
        assertThat(fixture.count("stored_files")).isEqualTo(filesBefore);
    }

    @ParameterizedTest
    @ValueSource(strings = {"APPLIED", "DOC_PASSED", "INTERVIEW", "FINAL_PASSED", "REJECTED"})
    @DisplayName("준비 중이 아니면 새 버전 올리기는 409 DOCUMENTS_LOCKED 이고 파일도 남지 않는다")
    void uploadVersionLocked(String applicationStatus) throws Exception {
        Long applicationId = application(applicationStatus);
        fixture.attach(applicationId, "RESUME", version("RESUME", "이력서"));

        uploadVersion(applicationId, "RESUME", file("resume.pdf"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.error.code").value("DOCUMENTS_LOCKED"));

        assertThat(fixture.files()).isEmpty();
        assertThat(fixture.count("stored_files")).isEqualTo(1);
    }

    @Test
    @DisplayName("없는 지원과 다른 사용자의 지원에 새 버전을 올리면 404 이고 파일도 남지 않는다")
    void uploadVersionToOthers() throws Exception {
        Long other = fixture.createUser();
        Long othersApplicationId = fixture.addApplication(other, "회사", "공고", "PREPARING");
        fixture.attach(
                othersApplicationId,
                "RESUME",
                fixture.addVersion(fixture.addDocument(other, "RESUME", "남의 이력서"), 1, null, null));

        for (Long applicationId : List.of(othersApplicationId, 999_999_999L)) {
            uploadVersion(applicationId, "RESUME", file("resume.pdf"))
                    .andExpect(status().isNotFound())
                    .andExpect(jsonPath("$.error.code").value("NOT_FOUND"));
        }

        assertThat(fixture.files()).isEmpty();
        assertThat(fixture.count("stored_files")).isEqualTo(1);
    }

    @Test
    @DisplayName("거절할 지원에 새 버전을 올리면 파일을 처리하기 전에 거절한다")
    void rejectVersionBeforeReadingFile() throws Exception {
        Long lockedId = application("APPLIED");
        fixture.attach(lockedId, "RESUME", version("RESUME", "이력서"));

        uploadVersion(lockedId, "RESUME", unsupportedFile())
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.error.code").value("DOCUMENTS_LOCKED"));
        for (Long applicationId : List.of(application("PREPARING"), 999_999_999L)) {
            uploadVersion(applicationId, "RESUME", unsupportedFile())
                    .andExpect(status().isNotFound())
                    .andExpect(jsonPath("$.error.code").value("NOT_FOUND"));
        }
    }

    @Test
    @DisplayName("파일을 처리하는 사이에 상태가 바뀌면 새 버전 올리기는 409 DOCUMENTS_LOCKED 이고 파일도 남지 않는다")
    void uploadVersionWhileStatusChanges() throws Exception {
        Long applicationId = application("PREPARING");
        fixture.attach(applicationId, "RESUME", version("RESUME", "이력서"));

        changeStatusAfterFileIsStored(applicationId, () -> uploadVersion(applicationId, "RESUME", file("resume.pdf")))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.error.code").value("DOCUMENTS_LOCKED"));

        assertThat(fixture.files()).isEmpty();
        assertThat(fixture.count("stored_files")).isEqualTo(1);
    }

    @ParameterizedTest
    @ValueSource(strings = {"ETC", "UNKNOWN"})
    @DisplayName("ETC 칸과 없는 칸 이름에 새 버전을 올리면 400 VALIDATION_FAILED 다")
    void uploadVersionToInvalidSlot(String docType) throws Exception {
        uploadVersion(application("PREPARING"), docType, file("a.pdf"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.code").value("VALIDATION_FAILED"));

        assertThat(fixture.files()).isEmpty();
    }

    @Test
    @DisplayName("새 버전도 파일 필수, 형식, 크기, 용량 한도를 지킨다")
    void uploadVersionLimits() throws Exception {
        Long applicationId = application("PREPARING");
        fixture.attach(applicationId, "RESUME", version("RESUME", "이력서"));

        perform(multipart("/api/v1/applications/{id}/documents/RESUME/versions", applicationId))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.fieldErrors[0].reason").value("파일을 골라 주세요."));
        uploadVersion(applicationId, "RESUME", unsupportedFile())
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.code").value("UNSUPPORTED_FILE_TYPE"));
        uploadVersion(
                        applicationId,
                        "RESUME",
                        new MockMultipartFile("file", "a.pdf", "application/pdf", new byte[30 * 1024 * 1024 + 1]))
                .andExpect(status().is(413))
                .andExpect(jsonPath("$.error.code").value("FILE_TOO_LARGE"));
        fixture.useStorage(userId, 200 * 1024 * 1024 - TestFiles.pdf().length);
        uploadVersion(applicationId, "RESUME", file("a.pdf"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.error.code").value("STORAGE_LIMIT_EXCEEDED"));

        assertThat(fixture.files()).isEmpty();
    }

    @Test
    @DisplayName("동시에 올려도 모두 저장하고 버전 번호가 겹치지 않는다")
    void uploadVersionsTogether() throws Exception {
        Long applicationId = application("PREPARING");
        fixture.attach(applicationId, "RESUME", version("RESUME", "이력서"));
        int count = 4;
        CyclicBarrier start = new CyclicBarrier(count);

        List<Integer> versionNos = new ArrayList<>();
        try (ExecutorService executor = Executors.newFixedThreadPool(count)) {
            List<Future<String>> uploads = new ArrayList<>();
            for (int i = 0; i < count; i++) {
                uploads.add(executor.submit(() -> {
                    start.await();
                    return body(uploadVersion(applicationId, "RESUME", file("a.pdf")));
                }));
            }
            for (Future<String> upload : uploads) {
                versionNos.add(JsonPath.read(upload.get(30, TimeUnit.SECONDS), "$.data.versionNo"));
            }
        }

        assertThat(versionNos).containsExactlyInAnyOrder(2, 3, 4, 5);
    }

    @Test
    @DisplayName("새 파일을 올려서 붙이면 201 로 내 문서에 새 문서와 v1 을 만들고, 그 v1 을 지원에 붙인다")
    void uploadAndAttach() throws Exception {
        Long applicationId = application("PREPARING");

        String response = body(uploadDocument(applicationId, "RESUME", "토스 이력서", file("resume_new.pdf"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.data.version.versionNo").value(1))
                .andExpect(jsonPath("$.data.version.fileName").value("resume_new.pdf"))
                .andExpect(jsonPath("$.data.version.extractFailed").value(false))
                .andExpect(jsonPath("$.data.reviewStatus").value((Object) null)));

        Integer documentId = JsonPath.read(response, "$.data.documentId");
        perform(get("/api/v1/documents/{id}", documentId))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.docType").value("RESUME"))
                .andExpect(jsonPath("$.data.name").value("토스 이력서"))
                .andExpect(jsonPath("$.data.versions.length()").value(1))
                .andExpect(jsonPath("$.data.versions[0].memo").value("메모"))
                .andExpect(
                        jsonPath("$.data.attachedApplications[0].applicationId").value(applicationId))
                .andExpect(jsonPath("$.data.attachedApplications[0].versionNo").value(1));
    }

    @Test
    @DisplayName("이미 붙은 문서가 있으면 바꾼다. 공고 안 버전과 그 파일은 지우고, 원래 문서는 내 문서에 남긴다")
    void uploadAndReplace() throws Exception {
        Long applicationId = application("PREPARING");
        Long oldDocumentId = fixture.addDocument(userId, "RESUME", "예전 이력서");
        fixture.attach(applicationId, "RESUME", fixture.addVersion(oldDocumentId, 1, null, null));
        uploadVersion(applicationId, "RESUME", file("resume_toss.pdf")).andExpect(status().isCreated());
        String postingFileKey = fixture.files().getFirst().getFileName().toString();

        uploadDocument(applicationId, "RESUME", "새 이력서", file("resume_new.pdf")).andExpect(status().isCreated());

        perform(get("/api/v1/applications"))
                .andExpect(jsonPath("$.data.items[0].documents.RESUME.documentName")
                        .value("새 이력서"))
                .andExpect(jsonPath("$.data.items[0].documents.RESUME.label").value("v1에서 시작"));
        perform(get("/api/v1/documents/{id}", oldDocumentId))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.attachedApplications").isEmpty());
        assertThat(fixture.isDeletionRequested(postingFileKey)).isTrue();
    }

    @Test
    @DisplayName("준비 중이 아니면 새 파일 붙이기는 409 DOCUMENTS_LOCKED 이고 내 문서도 파일도 만들지 않는다")
    void uploadAndAttachLocked() throws Exception {
        uploadDocument(application("APPLIED"), "RESUME", "이력서", file("resume.pdf"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.error.code").value("DOCUMENTS_LOCKED"));

        assertNothingSaved();
    }

    @Test
    @DisplayName("없는 지원과 다른 사용자의 지원에 새 파일을 붙이면 404 이고 내 문서도 파일도 만들지 않는다")
    void uploadAndAttachToOthers() throws Exception {
        Long othersApplicationId = fixture.addApplication(fixture.createUser(), "회사", "공고", "PREPARING");

        for (Long applicationId : List.of(othersApplicationId, 999_999_999L)) {
            uploadDocument(applicationId, "RESUME", "이력서", file("resume.pdf"))
                    .andExpect(status().isNotFound())
                    .andExpect(jsonPath("$.error.code").value("NOT_FOUND"));
        }

        assertNothingSaved();
    }

    @Test
    @DisplayName("거절할 지원에 새 파일을 붙이면 파일을 처리하기 전에 거절한다")
    void rejectAttachBeforeReadingFile() throws Exception {
        uploadDocument(application("APPLIED"), "RESUME", "이력서", unsupportedFile())
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.error.code").value("DOCUMENTS_LOCKED"));
        uploadDocument(999_999_999L, "RESUME", "이력서", unsupportedFile())
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.error.code").value("NOT_FOUND"));
    }

    @Test
    @DisplayName("파일을 처리하는 사이에 상태가 바뀌면 새 파일 붙이기는 409 DOCUMENTS_LOCKED 이고 내 문서도 파일도 만들지 않는다")
    void uploadAndAttachWhileStatusChanges() throws Exception {
        Long applicationId = application("PREPARING");

        changeStatusAfterFileIsStored(
                        applicationId, () -> uploadDocument(applicationId, "RESUME", "이력서", file("resume.pdf")))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.error.code").value("DOCUMENTS_LOCKED"));

        assertNothingSaved();
    }

    @ParameterizedTest
    @ValueSource(strings = {"ETC", "UNKNOWN"})
    @DisplayName("ETC 칸과 없는 칸 이름에 새 파일을 붙이면 400 VALIDATION_FAILED 다")
    void uploadAndAttachToInvalidSlot(String docType) throws Exception {
        uploadDocument(application("PREPARING"), docType, "기타", file("a.pdf"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.code").value("VALIDATION_FAILED"));

        assertNothingSaved();
    }

    @ParameterizedTest
    @ValueSource(ints = {0, 101})
    @DisplayName("문서 이름이 없거나 100자를 넘으면 400 이다")
    void uploadAndAttachNameLength(int length) throws Exception {
        uploadDocument(application("PREPARING"), "RESUME", "가".repeat(length), file("a.pdf"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.fieldErrors[0].field").value("name"));

        assertNothingSaved();
    }

    @Test
    @DisplayName("그 종류의 첫 문서일 때만 autoBase 가 true 다")
    void uploadAndAttachAutoBase() throws Exception {
        Long applicationId = application("PREPARING");

        uploadDocument(applicationId, "RESUME", "첫 이력서", file("a.pdf"))
                .andExpect(jsonPath("$.data.autoBase").value(true));
        uploadDocument(applicationId, "RESUME", "둘째 이력서", file("b.pdf"))
                .andExpect(jsonPath("$.data.autoBase").value(false));
    }

    @Test
    @DisplayName("공고 안 버전의 파일을 올린 그대로 받고, 한글 이름은 UTF-8 로 적어 준다")
    void download() throws Exception {
        byte[] docx = TestFiles.docx();
        MockMultipartFile file = new MockMultipartFile("file", "이력서 최종.docx", null, docx);

        perform(get("/api/v1/application-document-versions/{id}/file", uploadedVersionId(file)))
                .andExpect(status().isOk())
                .andExpect(content().bytes(docx))
                .andExpect(content()
                        .contentType("application/vnd.openxmlformats-officedocument.wordprocessingml.document"))
                .andExpect(header().string(HttpHeaders.CONTENT_DISPOSITION, startsWith("attachment;")))
                .andExpect(header().string(
                                HttpHeaders.CONTENT_DISPOSITION,
                                containsString(
                                        "filename*=UTF-8''%EC%9D%B4%EB%A0%A5%EC%84%9C%20%EC%B5%9C%EC%A2%85.docx")));
    }

    @Test
    @DisplayName("없는 버전과 다른 사용자의 버전을 받으면 404 다")
    void downloadNotFound() throws Exception {
        Integer othersVersionId = uploadedVersionId(file("resume.pdf"));
        userId = fixture.createUser();

        for (long versionId : List.of(othersVersionId.longValue(), 999_999_999L)) {
            perform(get("/api/v1/application-document-versions/{id}/file", versionId))
                    .andExpect(status().isNotFound())
                    .andExpect(jsonPath("$.error.code").value("NOT_FOUND"));
        }
    }

    private Integer uploadedVersionId(MockMultipartFile file) throws Exception {
        Long applicationId = application("PREPARING");
        fixture.attach(applicationId, "RESUME", version("RESUME", "이력서"));
        return JsonPath.read(body(uploadVersion(applicationId, "RESUME", file)), "$.data.id");
    }

    private void assertNothingSaved() throws Exception {
        assertThat(fixture.count("documents")).isZero();
        assertThat(fixture.count("stored_files")).isZero();
        assertThat(fixture.files()).isEmpty();
    }

    private ResultActions uploadDocument(Long applicationId, String docType, String name, MockMultipartFile file)
            throws Exception {
        return perform(multipart("/api/v1/applications/{id}/documents/{docType}/files", applicationId, docType)
                .file(file)
                .param("name", name)
                .param("memo", "메모"));
    }

    private ResultActions changeStatusAfterFileIsStored(Long applicationId, Callable<ResultActions> upload)
            throws Exception {
        try (ExecutorService executor = Executors.newSingleThreadExecutor()) {
            Future<ResultActions> uploading = transactionTemplate.execute(tx -> {
                jdbc.queryForList("select id from users where id = ? for update", userId);
                Future<ResultActions> started = executor.submit(upload);
                waitForStoredFile();
                jdbc.update("update applications set status = 'APPLIED' where id = ?", applicationId);
                return started;
            });
            return uploading.get(30, TimeUnit.SECONDS);
        }
    }

    private void waitForStoredFile() {
        try {
            for (int i = 0; i < 100 && fixture.files().isEmpty(); i++) {
                Thread.sleep(100);
            }
            assertThat(fixture.files()).hasSize(1);
        } catch (IOException | InterruptedException e) {
            throw new IllegalStateException(e);
        }
    }

    private static String body(ResultActions result) throws Exception {
        return result.andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
    }

    private Long application(String status) {
        return fixture.addApplication(userId, "회사", "공고", status);
    }

    private Long version(String docType, String documentName) {
        return fixture.addVersion(fixture.addDocument(userId, docType, documentName), 1, null, null);
    }

    private ResultActions attach(Long applicationId, Long versionId) throws Exception {
        return perform(put("/api/v1/applications/{id}/documents/RESUME", applicationId)
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"documentVersionId\": %d}".formatted(versionId)));
    }

    private ResultActions uploadVersion(Long applicationId, String docType, MockMultipartFile file) throws Exception {
        return perform(multipart("/api/v1/applications/{id}/documents/{docType}/versions", applicationId, docType)
                .file(file));
    }

    private ResultActions perform(AbstractMockHttpServletRequestBuilder<?> request) throws Exception {
        return mockMvc.perform(request.with(
                authentication(new UsernamePasswordAuthenticationToken(new LoginUser(userId), null, List.of()))));
    }

    private static MockMultipartFile unsupportedFile() {
        return new MockMultipartFile("file", "a.txt", "text/plain", new byte[] {'a'});
    }

    private static MockMultipartFile file(String name) throws Exception {
        return new MockMultipartFile("file", name, "application/pdf", TestFiles.pdf());
    }
}
