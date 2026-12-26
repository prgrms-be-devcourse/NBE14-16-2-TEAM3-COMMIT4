package com.back.domain.document.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.verify;

import com.back.domain.document.dto.DocumentUploadRequest;
import com.back.domain.document.dto.DocumentUploadResponse;
import com.back.domain.document.dto.VersionUploadRequest;
import com.back.domain.document.entity.DocType;
import com.back.domain.document.repository.DocumentRepository;
import com.back.domain.document.repository.DocumentVersionRepository;
import com.back.domain.document.repository.StoredFileRepository;
import com.back.domain.document.support.DocumentFixture;
import com.back.domain.document.support.TestFiles;
import com.back.global.exception.BusinessException;
import com.back.global.exception.ErrorCode;
import com.back.support.IntegrationTest;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.AdditionalAnswers;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.transaction.CannotCreateTransactionException;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.TransactionStatus;
import org.springframework.transaction.support.TransactionTemplate;

/** 제한 시간을 짧게 준 추출기로 바꿔 끼워 업로드 흐름을 확인한다. */
@IntegrationTest
@ExtendWith(OutputCaptureExtension.class)
class DocumentServiceTest {

    private static final String FILE_NAME = "resume-for-test.pdf";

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
        service = service(documentVersionRepository, transactionTemplate);
    }

    private DocumentService service(DocumentVersionRepository versions, TransactionTemplate transactions) {
        return new DocumentService(
                documentRepository,
                versions,
                storedFileRepository,
                fileStorage,
                parser,
                transactions,
                mock(DocumentAiReviewService.class));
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

    @Test
    @DisplayName("커밋하기 전에 DB 저장이 실패하면 롤백이 확실하므로 파일을 지운다")
    void rollback() throws Exception {
        Long documentId =
                service.upload(userId, DocType.RESUME, request(TestFiles.pdf())).documentId();
        DocumentVersionRepository versions =
                mock(DocumentVersionRepository.class, AdditionalAnswers.delegatesTo(documentVersionRepository));
        doAnswer(call -> {
                    Object saved = documentVersionRepository.save(call.getArgument(0));
                    // 같은 트랜잭션에서 문서 행을 없애, 마지막에 보내는 문서 update 만 실패하게 한다
                    jdbc.update("delete from documents where id = ?", documentId);
                    return saved;
                })
                .when(versions)
                .save(any());

        assertThatThrownBy(() -> service(versions, transactionTemplate)
                        .uploadVersion(userId, documentId, new VersionUploadRequest(file(TestFiles.pdf()), null)))
                .isInstanceOf(OptimisticLockingFailureException.class);

        assertThat(fixture.count("stored_files")).isEqualTo(1);
        assertThat(fixture.files()).hasSize(1);
    }

    @Test
    @DisplayName("DB 는 커밋됐는데 응답에서 오류가 나면 파일을 남기고 storageKey 를 로그에 적는다. 그 버전은 받을 수 있다")
    void commitResultUnknown(CapturedOutput output) throws Exception {
        byte[] pdf = TestFiles.pdf();
        TransactionTemplate lostResponse = new TransactionTemplate(new FakeTransactionManager() {
            @Override
            public void commit(TransactionStatus status) {
                super.commit(status);
                throw new DataAccessResourceFailureException("커밋 응답이 끊김");
            }
        });

        assertThatThrownBy(() ->
                        service(documentVersionRepository, lostResponse).upload(userId, DocType.RESUME, request(pdf)))
                .isInstanceOf(DataAccessResourceFailureException.class);

        assertThat(fixture.files()).hasSize(1);
        Long versionId = jdbc.queryForObject(
                "select v.id from document_versions v join documents d on d.id = v.document_id where d.user_id = ?",
                Long.class,
                userId);
        assertThat(service.download(userId, versionId).content().getContentAsByteArray())
                .isEqualTo(pdf);
        String storageKey =
                jdbc.queryForObject("select storage_key from stored_files where user_id = ?", String.class, userId);
        assertThat(output.getAll().lines().filter(line -> line.contains("storageKey=" + storageKey)))
                .singleElement()
                .satisfies(line -> assertThat(line).doesNotContain(FILE_NAME, TestFiles.TEXT));
    }

    @Test
    @DisplayName("트랜잭션을 시작하지 못하면 커밋됐을 수 없으므로 파일을 지운다")
    void transactionNotStarted() throws Exception {
        TransactionTemplate noConnection = new TransactionTemplate(new FakeTransactionManager() {
            @Override
            public TransactionStatus getTransaction(TransactionDefinition definition) {
                // 추출과 저장까지는 끝난 뒤라 파일이 있다
                assertThat(files()).hasSize(1);
                throw new CannotCreateTransactionException("연결을 얻지 못함");
            }
        });

        assertThatThrownBy(() -> service(documentVersionRepository, noConnection)
                        .upload(userId, DocType.RESUME, request(TestFiles.pdf())))
                .isInstanceOf(CannotCreateTransactionException.class);

        assertThat(fixture.files()).isEmpty();
    }

    /** 진짜 트랜잭션 매니저에 맡기되, 테스트마다 한 군데만 실패하게 바꾼다. */
    private class FakeTransactionManager implements PlatformTransactionManager {

        private final PlatformTransactionManager real = transactionTemplate.getTransactionManager();

        @Override
        public TransactionStatus getTransaction(TransactionDefinition definition) {
            return real.getTransaction(definition);
        }

        @Override
        public void commit(TransactionStatus status) {
            real.commit(status);
        }

        @Override
        public void rollback(TransactionStatus status) {
            real.rollback(status);
        }

        List<Path> files() {
            try {
                return fixture.files();
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            }
        }
    }

    private static void assertStorageLimit(BusinessException e, long usedBytes) {
        assertThat(e.getErrorCode()).isEqualTo(ErrorCode.STORAGE_LIMIT_EXCEEDED);
        assertThat(e.getDetails())
                .isEqualTo(Map.of("usedBytes", usedBytes, "limitBytes", DocumentService.MAX_TOTAL_BYTES));
    }

    private static DocumentUploadRequest request(byte[] pdf) {
        return new DocumentUploadRequest("이력서", file(pdf), null);
    }

    private static MockMultipartFile file(byte[] pdf) {
        return new MockMultipartFile("file", FILE_NAME, null, pdf);
    }
}
