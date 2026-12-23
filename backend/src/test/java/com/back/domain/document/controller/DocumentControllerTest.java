package com.back.domain.document.controller;

import static com.back.domain.document.support.DocumentFixture.MB;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.within;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.back.domain.document.dto.DocumentUploadRequest;
import com.back.domain.document.dto.VersionUploadRequest;
import com.back.domain.document.entity.DocType;
import com.back.domain.document.service.DocumentService;
import com.back.domain.document.support.DocumentFixture;
import com.back.domain.document.support.TestFiles;
import com.back.global.exception.BusinessException;
import com.back.global.exception.ErrorCode;
import com.back.global.security.JwtProvider;
import com.back.global.security.LoginUser;
import com.back.support.IntegrationTest;
import java.nio.file.Files;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.dao.DataAccessException;
import org.springframework.http.HttpHeaders;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockMultipartHttpServletRequestBuilder;
import org.springframework.test.web.servlet.request.RequestPostProcessor;

/** 동시 업로드까지 확인해야 해서 @Transactional 을 붙이지 않고, 테스트마다 직접 지운다. */
@IntegrationTest
@AutoConfigureMockMvc
@ExtendWith(OutputCaptureExtension.class)
class DocumentControllerTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private DocumentService documentService;

    @Autowired
    private JwtProvider jwtProvider;

    @Autowired
    private JdbcTemplate jdbc;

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

    // ---------- 문서 올리기 ----------

    @Test
    @DisplayName("문서를 올리면 201 과 v1 을 주고, 파일과 행을 저장한다. 베이스는 만들지 않는다")
    void upload() throws Exception {
        upload(userId, "RESUME", "백엔드 이력서", "첫 버전", file("resume.pdf", TestFiles.pdf()))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.data.documentId").isNumber())
                .andExpect(jsonPath("$.data.version.id").isNumber())
                .andExpect(jsonPath("$.data.version.versionNo").value(1))
                .andExpect(jsonPath("$.data.version.fileName").value("resume.pdf"))
                .andExpect(jsonPath("$.data.version.extractFailed").value(false))
                .andExpect(jsonPath("$.data.autoBase").value(true))
                .andExpect(jsonPath("$.data.reviewStatus").value((Object) null));

        Map<String, Object> row = jdbc.queryForMap("""
                select d.user_id, d.doc_type, d.name, d.last_version_no, v.version_no, v.memo,
                       f.storage_key, f.size_bytes, f.mime_type, f.extracted_text, f.extract_status
                from document_versions v
                join documents d on d.id = v.document_id
                join stored_files f on f.id = v.stored_file_id
                where d.user_id = ?
                """, userId);
        assertThat(row)
                .containsEntry("user_id", userId)
                .containsEntry("doc_type", "RESUME")
                .containsEntry("name", "백엔드 이력서")
                .containsEntry("last_version_no", 1)
                .containsEntry("version_no", 1)
                .containsEntry("memo", "첫 버전")
                .containsEntry("size_bytes", (long) TestFiles.pdf().length)
                .containsEntry("mime_type", "application/pdf")
                .containsEntry("extracted_text", TestFiles.TEXT)
                .containsEntry("extract_status", "SUCCESS");
        assertThat(fixture.files())
                .singleElement()
                .satisfies(path -> assertThat(path.getFileName().toString()).isEqualTo(row.get("storage_key")));
        assertThat(fixture.count("base_documents")).isZero();
    }

    @Test
    @DisplayName("시각은 한국 시간으로 저장한다")
    void koreanTime() throws Exception {
        uploadOk(file("resume.pdf", TestFiles.pdf()));

        LocalDateTime now = LocalDateTime.now(ZoneId.of("Asia/Seoul"));
        assertThat(jdbc.queryForObject(
                        "select uploaded_at from stored_files where user_id = ?", LocalDateTime.class, userId))
                .isCloseTo(now, within(1, ChronoUnit.MINUTES));
        assertThat(jdbc.queryForObject(
                        "select created_at from documents where user_id = ?", LocalDateTime.class, userId))
                .isCloseTo(now, within(1, ChronoUnit.MINUTES));
        assertThat(jdbc.queryForObject(
                        "select created_at from document_versions where id = ?", LocalDateTime.class, versionId(1)))
                .isCloseTo(now, within(1, ChronoUnit.MINUTES));
    }

    @Test
    @DisplayName("글자를 뽑지 못해도 올리기는 성공하고 추출 실패로 저장한다")
    void uploadWithoutText() throws Exception {
        upload(userId, "RESUME", "스캔 이력서", null, file("scan.pdf", TestFiles.blankPdf()))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.data.version.extractFailed").value(true))
                .andExpect(jsonPath("$.data.autoBase").value(true));

        assertThat(jdbc.queryForMap(
                        "select extract_status, extracted_text from stored_files where user_id = ?", userId))
                .containsEntry("extract_status", "FAILED")
                .containsEntry("extracted_text", null);
    }

    @ParameterizedTest(name = "이름 {0}자, 메모 {1}자 -> {2}")
    @CsvSource({"1,0,201", "100,500,201", "0,0,400", "101,0,400", "1,501,400"})
    @DisplayName("이름은 1~100자, 메모는 500자까지다")
    void nameAndMemoLength(int nameLength, int memoLength, int expected) throws Exception {
        upload(userId, "RESUME", "가".repeat(nameLength), "가".repeat(memoLength), file("a.pdf", TestFiles.pdf()))
                .andExpect(status().is(expected));

        assertThat(fixture.files()).hasSize(expected == 201 ? 1 : 0);
    }

    @Test
    @DisplayName("이름, 종류, 파일이 없거나 종류가 틀리면 400")
    void missingInput() throws Exception {
        mockMvc.perform(multipart("/api/v1/documents")
                        .file(file("a.pdf", TestFiles.pdf()))
                        .param("docType", "RESUME")
                        .with(login(userId)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.fieldErrors[0].field").value("name"));
        mockMvc.perform(multipart("/api/v1/documents")
                        .param("docType", "RESUME")
                        .param("name", "이력서")
                        .with(login(userId)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.fieldErrors[0].field").value("file"));
        mockMvc.perform(multipart("/api/v1/documents")
                        .file(file("a.pdf", TestFiles.pdf()))
                        .param("name", "이력서")
                        .with(login(userId)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.code").value("VALIDATION_FAILED"));
        upload(userId, "WRONG", "이력서", null, file("a.pdf", TestFiles.pdf()))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.code").value("VALIDATION_FAILED"));
    }

    @Test
    @DisplayName("빈 파일, 255자가 넘는 파일 이름, 지원하지 않는 형식은 400")
    void badFile() throws Exception {
        upload(userId, "RESUME", "이력서", null, file("a.pdf", new byte[0]))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.code").value("VALIDATION_FAILED"));
        upload(userId, "RESUME", "이력서", null, file("a".repeat(252) + ".pdf", TestFiles.pdf()))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.code").value("VALIDATION_FAILED"));
        upload(userId, "RESUME", "이력서", null, file("a.txt", new byte[] {'a'}))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.code").value("UNSUPPORTED_FILE_TYPE"));

        assertThat(fixture.files()).isEmpty();
        assertThat(fixture.count("stored_files")).isZero();
    }

    @Test
    @DisplayName("합계가 정확히 200MB 면 성공하고, 1바이트라도 넘으면 409 이고 파일도 남지 않는다")
    void storageLimit() throws Exception {
        byte[] pdf = TestFiles.pdf();
        fixture.useStorage(userId, 200 * MB - pdf.length);

        uploadOk(file("a.pdf", pdf));
        upload(userId, "RESUME", "이력서", null, file("b.html", TestFiles.html("b")))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.error.code").value("STORAGE_LIMIT_EXCEEDED"))
                .andExpect(jsonPath("$.error.details.usedBytes").value(200 * MB))
                .andExpect(jsonPath("$.error.details.limitBytes").value(200 * MB));

        assertThat(fixture.files()).hasSize(1);
        assertThat(fixture.count("documents")).isEqualTo(1);
    }

    @Test
    @DisplayName("남이 쓴 용량은 내 한도에 들어가지 않는다")
    void storageLimitIsPerUser() throws Exception {
        fixture.useStorage(fixture.createUser(), 200 * MB);

        uploadOk(file("a.pdf", TestFiles.pdf()));
    }

    @Test
    @DisplayName("autoBase 는 그 종류의 첫 문서일 때만 true 이고, 기타는 항상 false 다")
    void autoBase() throws Exception {
        assertAutoBase(userId, "RESUME", true);
        assertAutoBase(userId, "RESUME", false);
        assertAutoBase(userId, "PORTFOLIO", true);
        assertAutoBase(userId, "ETC", false);
        assertAutoBase(fixture.createUser(), "RESUME", true);
    }

    @Test
    @DisplayName("DB 저장이 실패하면 실제 파일도 행도 남지 않는다")
    void dbFailure() throws Exception {
        // 컨트롤러의 검증을 건너뛰고 DB 칸(100자)보다 긴 이름을 넣어 진짜 DB 오류를 낸다
        DocumentUploadRequest request =
                new DocumentUploadRequest("a".repeat(101), file("a.pdf", TestFiles.pdf()), null);

        assertThatThrownBy(() -> documentService.upload(userId, DocType.RESUME, request))
                .isInstanceOf(DataAccessException.class);

        assertThat(fixture.files()).isEmpty();
        assertThat(fixture.count("stored_files")).isZero();
    }

    @Test
    @DisplayName("진짜 Access 토큰으로 올리고 받을 수 있고, 토큰의 사용자로 저장한다")
    void realToken() throws Exception {
        String authorization = "Bearer " + jwtProvider.createAccessToken(userId);
        byte[] pdf = TestFiles.pdf();

        mockMvc.perform(multipart("/api/v1/documents")
                        .file(file("resume.pdf", pdf))
                        .param("docType", "RESUME")
                        .param("name", "이력서")
                        .header(HttpHeaders.AUTHORIZATION, authorization))
                .andExpect(status().isCreated());
        assertThat(fixture.count("documents")).isEqualTo(1);

        mockMvc.perform(get("/api/v1/document-versions/{id}/file", versionId(1))
                        .header(HttpHeaders.AUTHORIZATION, authorization))
                .andExpect(status().isOk())
                .andExpect(content().bytes(pdf));
    }

    @Test
    @DisplayName("토큰은 맞지만 탈퇴해서 사용자가 없으면 401 이고 파일도 남지 않는다")
    void withdrawnUser() throws Exception {
        upload(999_999_999L, "RESUME", "이력서", null, file("a.pdf", TestFiles.pdf()))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.error.code").value("LOGIN_REQUIRED"));

        assertThat(fixture.files()).isEmpty();
    }

    @Test
    @DisplayName("로그인하지 않으면 세 API 모두 401")
    void unauthorized() throws Exception {
        mockMvc.perform(multipart("/api/v1/documents")
                        .file(file("a.pdf", TestFiles.pdf()))
                        .param("docType", "RESUME")
                        .param("name", "이력서"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.error.code").value("LOGIN_REQUIRED"));
        mockMvc.perform(multipart("/api/v1/documents/1/versions").file(file("a.pdf", TestFiles.pdf())))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.error.code").value("LOGIN_REQUIRED"));
        mockMvc.perform(get("/api/v1/document-versions/1/file"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.error.code").value("LOGIN_REQUIRED"));
    }

    // ---------- 새 버전 올리기 ----------

    @Test
    @DisplayName("새 버전을 올리면 201 과 다음 번호를 준다. 베이스는 바뀌지 않는다")
    void uploadVersion() throws Exception {
        uploadOk(file("v1.pdf", TestFiles.pdf()));
        Long v1 = versionId(1);
        jdbc.update("insert into base_documents values (?, 'RESUME', ?)", userId, v1);

        uploadVersion(userId, documentId(), file("v2.docx", TestFiles.docx()))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.data.id").isNumber())
                .andExpect(jsonPath("$.data.versionNo").value(2))
                .andExpect(jsonPath("$.data.fileName").value("v2.docx"))
                .andExpect(jsonPath("$.data.extractFailed").value(false));

        assertThat(jdbc.queryForObject(
                        "select last_version_no from documents where user_id = ?", Integer.class, userId))
                .isEqualTo(2);
        assertThat(jdbc.queryForObject("select memo from document_versions where id = ?", String.class, versionId(2)))
                .isEqualTo("고침");
        assertThat(jdbc.queryForObject(
                        "select document_version_id from base_documents where user_id = ?", Long.class, userId))
                .isEqualTo(v1);
    }

    @Test
    @DisplayName("버전을 지웠어도 지금까지 쓴 가장 큰 번호의 다음을 준다")
    void versionNumberIsNotReused() throws Exception {
        uploadOk(file("v1.pdf", TestFiles.pdf()));
        uploadVersion(userId, documentId(), file("v2.pdf", TestFiles.pdf())).andExpect(status().isCreated());
        uploadVersion(userId, documentId(), file("v3.pdf", TestFiles.pdf())).andExpect(status().isCreated());

        jdbc.update("delete from document_versions where id = ?", versionId(2));
        uploadVersion(userId, documentId(), file("v4.pdf", TestFiles.pdf()))
                .andExpect(jsonPath("$.data.versionNo").value(4));

        jdbc.update("delete from document_versions where id = ?", versionId(4));
        uploadVersion(userId, documentId(), file("v5.pdf", TestFiles.pdf()))
                .andExpect(jsonPath("$.data.versionNo").value(5));
    }

    @Test
    @DisplayName("없는 문서와 남의 문서에 올리면 404 이고 파일도 남지 않는다")
    void uploadVersionNotFound() throws Exception {
        uploadOk(file("v1.pdf", TestFiles.pdf()));
        Long other = fixture.createUser();

        uploadVersion(other, documentId(), file("v2.pdf", TestFiles.pdf()))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.error.code").value("NOT_FOUND"));
        uploadVersion(userId, 999_999_999L, file("v2.pdf", TestFiles.pdf())).andExpect(status().isNotFound());

        assertThat(fixture.files()).hasSize(1);
        assertThat(fixture.count("stored_files")).isEqualTo(1);
    }

    @Test
    @DisplayName("새 버전도 메모 길이, 형식, 용량 한도를 지킨다")
    void uploadVersionLimits() throws Exception {
        uploadOk(file("v1.pdf", TestFiles.pdf()));
        Long documentId = documentId();

        mockMvc.perform(multipart("/api/v1/documents/{id}/versions", documentId)
                        .file(file("v2.pdf", TestFiles.pdf()))
                        .param("memo", "가".repeat(501))
                        .with(login(userId)))
                .andExpect(status().isBadRequest());
        uploadVersion(userId, documentId, file("v2.txt", new byte[] {'a'}))
                .andExpect(jsonPath("$.error.code").value("UNSUPPORTED_FILE_TYPE"));
        fixture.useStorage(userId, 200 * MB - TestFiles.pdf().length);
        uploadVersion(userId, documentId, file("v2.pdf", TestFiles.pdf()))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.error.code").value("STORAGE_LIMIT_EXCEEDED"));

        assertThat(fixture.files()).hasSize(1);
    }

    @Test
    @DisplayName("동시에 올려도 버전 번호가 겹치지 않는다")
    void concurrentVersions() throws Exception {
        uploadOk(file("v1.pdf", TestFiles.pdf()));
        Long documentId = documentId();
        byte[] pdf = TestFiles.pdf();

        List<Object> results = runTogether(
                8,
                () -> documentService
                        .uploadVersion(userId, documentId, new VersionUploadRequest(file("v.pdf", pdf), null))
                        .versionNo());

        assertThat(results).containsExactlyInAnyOrder(2, 3, 4, 5, 6, 7, 8, 9);
    }

    @Test
    @DisplayName("한도 직전에 동시에 올리면 하나만 성공한다")
    void concurrentStorageLimit() throws Exception {
        byte[] pdf = TestFiles.pdf();
        fixture.useStorage(userId, 200 * MB - pdf.length);

        List<Object> results = runTogether(
                4,
                () -> documentService.upload(
                        userId, DocType.RESUME, new DocumentUploadRequest("이력서", file("a.pdf", pdf), null)));

        assertThat(results.stream().filter(ErrorCode.STORAGE_LIMIT_EXCEEDED::equals))
                .hasSize(3);
        assertThat(fixture.count("documents")).isEqualTo(1);
        assertThat(fixture.files()).hasSize(1);
    }

    // ---------- 파일 받기 ----------

    @Test
    @DisplayName("올린 파일을 그대로 받고, 한글 이름은 UTF-8 로 적어 준다")
    void download() throws Exception {
        byte[] docx = TestFiles.docx();
        uploadOk(file("이력서 최종.docx", docx));

        mockMvc.perform(get("/api/v1/document-versions/{id}/file", versionId(1)).with(login(userId)))
                .andExpect(status().isOk())
                .andExpect(content().bytes(docx))
                .andExpect(content()
                        .contentType("application/vnd.openxmlformats-officedocument.wordprocessingml.document"))
                .andExpect(header().longValue(HttpHeaders.CONTENT_LENGTH, docx.length))
                .andExpect(
                        header().string(
                                        HttpHeaders.CONTENT_DISPOSITION,
                                        org.hamcrest.Matchers.allOf(
                                                org.hamcrest.Matchers.startsWith("attachment;"),
                                                org.hamcrest.Matchers.containsString(
                                                        "filename*=UTF-8''%EC%9D%B4%EB%A0%A5%EC%84%9C%20%EC%B5%9C%EC%A2%85.docx"))));
    }

    @Test
    @DisplayName("맥에서 자모로 풀려 온 한글 이름은 합쳐서 저장한다")
    void normalizeFileName() throws Exception {
        String decomposed = java.text.Normalizer.normalize("이력서.pdf", java.text.Normalizer.Form.NFD);

        upload(userId, "RESUME", "이력서", null, file(decomposed, TestFiles.pdf()))
                .andExpect(jsonPath("$.data.version.fileName").value("이력서.pdf"));
    }

    @ParameterizedTest
    @ValueSource(strings = {"../../etc/이력서.pdf", "C:\\Users\\me\\이력서.pdf", "이력\r\n서\0.pdf"})
    @DisplayName("파일 이름에서 폴더 경로와 줄바꿈 같은 제어 문자는 뺀다")
    void cleanFileName(String fileName) throws Exception {
        upload(userId, "RESUME", "이력서", null, file(fileName, TestFiles.pdf()))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.data.version.fileName").value("이력서.pdf"));
    }

    @Test
    @DisplayName("없는 버전과 남의 버전은 404")
    void downloadNotFound() throws Exception {
        uploadOk(file("a.pdf", TestFiles.pdf()));

        mockMvc.perform(get("/api/v1/document-versions/{id}/file", versionId(1)).with(login(fixture.createUser())))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.error.code").value("NOT_FOUND"));
        mockMvc.perform(get("/api/v1/document-versions/999999999/file").with(login(userId)))
                .andExpect(status().isNotFound());
    }

    @Test
    @DisplayName("DB 에는 있는데 실제 파일이 없으면 500 이고 storageKey 를 로그에 남긴다")
    void downloadMissingFile(CapturedOutput output) throws Exception {
        uploadOk(file("a.pdf", TestFiles.pdf()));
        String storageKey =
                jdbc.queryForObject("select storage_key from stored_files where user_id = ?", String.class, userId);
        Files.delete(fixture.files().getFirst());

        mockMvc.perform(get("/api/v1/document-versions/{id}/file", versionId(1)).with(login(userId)))
                .andExpect(status().isInternalServerError())
                .andExpect(jsonPath("$.error.code").value("INTERNAL_ERROR"));

        assertThat(output).contains(storageKey);
    }

    // ---------- 도우미 ----------

    private void uploadOk(MockMultipartFile file) throws Exception {
        upload(userId, "RESUME", "이력서", null, file).andExpect(status().isCreated());
    }

    private void assertAutoBase(Long userId, String docType, boolean expected) throws Exception {
        upload(userId, docType, "문서", null, file("a.pdf", TestFiles.pdf()))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.data.autoBase").value(expected));
    }

    private ResultActions upload(Long userId, String docType, String name, String memo, MockMultipartFile file)
            throws Exception {
        MockMultipartHttpServletRequestBuilder request =
                multipart("/api/v1/documents").file(file);
        if (memo != null) {
            request.param("memo", memo);
        }
        return mockMvc.perform(
                request.param("docType", docType).param("name", name).with(login(userId)));
    }

    private ResultActions uploadVersion(Long userId, Long documentId, MockMultipartFile file) throws Exception {
        return mockMvc.perform(multipart("/api/v1/documents/{id}/versions", documentId)
                .file(file)
                .param("memo", "고침")
                .with(login(userId)));
    }

    private Long documentId() {
        return jdbc.queryForObject("select id from documents where user_id = ?", Long.class, userId);
    }

    private Long versionId(int versionNo) {
        return jdbc.queryForObject(
                "select v.id from document_versions v join documents d on d.id = v.document_id where d.user_id = ? and v.version_no = ?",
                Long.class,
                userId,
                versionNo);
    }

    private static MockMultipartFile file(String name, byte[] content) {
        // Content-Type 은 일부러 틀리게 보낸다. 서버는 이 값을 믿지 않아야 한다.
        return new MockMultipartFile("file", name, "image/png", content);
    }

    /** 토큰 검사를 건너뛰고 로그인한 것으로 한다. 진짜 토큰은 realToken() 에서 확인한다. */
    private static RequestPostProcessor login(Long userId) {
        return authentication(new UsernamePasswordAuthenticationToken(new LoginUser(userId), null, List.of()));
    }

    /** 여러 스레드를 동시에 출발시킨다. BusinessException 이 나면 결과 자리에 에러 코드를 넣는다. */
    private static List<Object> runTogether(int count, Callable<Object> task) throws Exception {
        CountDownLatch start = new CountDownLatch(1);
        List<Object> results = new ArrayList<>();
        try (ExecutorService executor = Executors.newFixedThreadPool(count)) {
            List<Future<Object>> futures = new ArrayList<>();
            for (int i = 0; i < count; i++) {
                futures.add(executor.submit(() -> {
                    start.await();
                    return task.call();
                }));
            }
            start.countDown();
            for (Future<Object> future : futures) {
                try {
                    results.add(future.get());
                } catch (ExecutionException e) {
                    if (!(e.getCause() instanceof BusinessException businessException)) {
                        throw e;
                    }
                    results.add(businessException.getErrorCode());
                }
            }
        }
        return results;
    }
}
