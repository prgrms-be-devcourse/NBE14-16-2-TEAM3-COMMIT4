package com.back.domain.document.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.verify;

import com.back.domain.document.dto.DocumentUploadRequest;
import com.back.domain.document.dto.DocumentUploadResponse;
import com.back.domain.document.entity.DocType;
import com.back.domain.document.repository.DocumentRepository;
import com.back.domain.document.repository.DocumentVersionRepository;
import com.back.domain.document.repository.StoredFileRepository;
import com.back.domain.document.support.DocumentFixture;
import com.back.domain.document.support.TestFiles;
import com.back.global.exception.BusinessException;
import com.back.global.exception.ErrorCode;
import com.back.support.IntegrationTest;
import java.time.Duration;
import java.util.Map;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.transaction.support.TransactionTemplate;

/** 제한 시간을 짧게 준 추출기로 바꿔 끼워 업로드 흐름을 확인한다. */
@IntegrationTest
class DocumentServiceTest {

    @Autowired
    private DocumentRepository documentRepository;

    @Autowired
    private DocumentVersionRepository documentVersionRepository;

    @Autowired
    private StoredFileRepository storedFileRepository;

    @Autowired
    private FileStorage fileStorage;

    @Autowired
    private TransactionTemplate transactionTemplate;

    @Autowired
    private JdbcTemplate jdbc;

    private DocumentFixture fixture;
    private DocumentFileParser parser;
    private DocumentService service;
    private Long userId;

    @BeforeEach
    void setUp(@Value("${app.storage.path}") String folder) throws Exception {
        fixture = new DocumentFixture(jdbc, folder);
        userId = fixture.createUser();
        parser = spy(new DocumentFileParser(Duration.ofMillis(300)));
        service = new DocumentService(
                documentRepository,
                documentVersionRepository,
                storedFileRepository,
                fileStorage,
                parser,
                transactionTemplate);
    }

    @AfterEach
    void tearDown() throws Exception {
        parser.close();
        fixture.clean();
    }

    @Test
    @DisplayName("글자 추출이 제한 시간을 넘어도 업로드는 성공하고 추출 실패로 저장한다")
    void extractionTimeout() throws Exception {
        DocumentUploadResponse response = service.upload(userId, DocType.RESUME, request(TestFiles.slowPdf(200)));

        assertThat(response.version().extractFailed()).isTrue();
        assertThat(jdbc.queryForObject(
                        "select extract_status from stored_files where user_id = ?", String.class, userId))
                .isEqualTo("FAILED");
        assertThat(fixture.files()).hasSize(1);
    }

    @Test
    @DisplayName("용량 한도를 넘는 업로드는 글자를 뽑기 전에 거절한다")
    void storageLimitBeforeExtraction() throws Exception {
        fixture.useStorage(userId, DocumentService.MAX_TOTAL_BYTES);

        assertThatThrownBy(() -> service.upload(userId, DocType.RESUME, request(TestFiles.pdf())))
                .isInstanceOfSatisfying(
                        BusinessException.class,
                        e -> assertThat(e.getErrorCode()).isEqualTo(ErrorCode.STORAGE_LIMIT_EXCEEDED));

        verify(parser, never()).extractText(any(), any());
    }

    @Test
    @DisplayName("추출하는 사이에 용량이 찼으면 잠근 뒤에 거절하고, 그때 쓴 양을 알려 준다")
    void storageLimitAfterLock() throws Exception {
        byte[] pdf = TestFiles.pdf();
        fixture.useStorage(userId, DocumentService.MAX_TOTAL_BYTES - pdf.length);
        doAnswer(call -> {
                    fixture.useStorage(userId, 1); // 다른 업로드가 먼저 끝난 상황
                    return call.callRealMethod();
                })
                .when(parser)
                .extractText(any(), any());

        assertThatThrownBy(() -> service.upload(userId, DocType.RESUME, request(pdf)))
                .isInstanceOfSatisfying(
                        BusinessException.class,
                        e -> assertStorageLimit(e, DocumentService.MAX_TOTAL_BYTES - pdf.length + 1));

        verify(parser).extractText(any(), any());
        assertThat(fixture.files()).isEmpty();
    }

    private static void assertStorageLimit(BusinessException e, long usedBytes) {
        assertThat(e.getErrorCode()).isEqualTo(ErrorCode.STORAGE_LIMIT_EXCEEDED);
        assertThat(e.getDetails())
                .isEqualTo(Map.of("usedBytes", usedBytes, "limitBytes", DocumentService.MAX_TOTAL_BYTES));
    }

    private static DocumentUploadRequest request(byte[] pdf) {
        return new DocumentUploadRequest("이력서", new MockMultipartFile("file", "a.pdf", null, pdf), null);
    }
}
