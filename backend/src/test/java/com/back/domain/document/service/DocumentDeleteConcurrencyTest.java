package com.back.domain.document.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.back.domain.document.entity.DocType;
import com.back.domain.document.repository.DocumentRepository;
import com.back.domain.document.repository.StoredFileRepository;
import com.back.domain.document.support.DocumentFixture;
import com.back.global.exception.BusinessException;
import com.back.global.exception.ErrorCode;
import com.back.support.IntegrationTest;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionTemplate;

/** 같은 회원의 삭제, 붙이기, 업로드, 이름 바꾸기, 베이스 정하기가 겹칠 때. 앞의 일을 커밋하지 않은 채로 뒤의 일을 시작해서 순서를 고정한다. */
@IntegrationTest
class DocumentDeleteConcurrencyTest {

    @Autowired
    private DocumentDeleteService deleteService;

    @Autowired
    private DocumentService documentService;

    @Autowired
    private BaseDocumentService baseDocumentService;

    @Autowired
    private DocumentRepository documentRepository;

    @Autowired
    private StoredFileCleaner cleaner;

    @Autowired
    private StoredFileRepository storedFileRepository;

    @Autowired
    private TransactionTemplate transactionTemplate;

    @Autowired
    private JdbcTemplate jdbc;

    private DocumentFixture fixture;
    private Long userId;
    private Long documentId;
    private Long v1;
    private Long applicationId;

    @BeforeEach
    void setUp(@Value("${app.storage.path}") String folder) throws Exception {
        fixture = new DocumentFixture(jdbc, folder);
        userId = fixture.createUser();
        documentId = fixture.addDocument(userId, "RESUME", "이력서");
        v1 = fixture.addVersion(documentId, 1, null, null);
        applicationId = fixture.addApplication(userId, "회사", "공고", "PREPARING");
    }

    @AfterEach
    void tearDown() throws Exception {
        fixture.clean();
    }

    @Test
    @DisplayName("남은 버전 2개를 동시에 하나씩 지우면 문서와 파일 행이 모두 사라진다")
    void lastTwoVersions() throws Exception {
        Long v2 = fixture.addVersion(documentId, 2, null, null);

        Object second = overlap(() -> deleteVersion(v1), () -> deleteVersion(v2));

        assertThat(second).isEqualTo("OK");
        assertThat(fixture.count("documents")).isZero();
        assertThat(fixture.count("stored_files")).isZero();
    }

    @Test
    @DisplayName("같은 버전을 동시에 두 번 지우면 나중 것은 404")
    void sameVersion() throws Exception {
        fixture.addVersion(documentId, 2, null, null);

        assertThat(overlap(() -> deleteVersion(v1), () -> deleteVersion(v1))).isEqualTo(ErrorCode.NOT_FOUND);
        assertThat(fixture.count("documents")).isEqualTo(1);
    }

    @Test
    @DisplayName("파일을 함께 쓰는 두 버전을 동시에 지우면 파일 행이 남지 않는다")
    void sharedFile() throws Exception {
        Long otherDocument = fixture.addDocument(userId, "RESUME", "같은 파일");
        Long sharing = fixture.addVersionWithFile(otherDocument, 1, null, fixture.fileIdOf(v1));

        Object second =
                overlap(() -> deleteVersion(v1), () -> deleteService.deleteVersion(userId, otherDocument, sharing));

        assertThat(second).isEqualTo("OK");
        assertThat(fixture.count("stored_files")).isZero();
    }

    @Test
    @DisplayName("버전 삭제와 떼기가 같은 파일을 동시에 놓으면 파일 행이 남지 않는다. 순서가 바뀌어도 같다")
    void deleteAndDetach() throws Exception {
        for (boolean deleteFirst : List.of(true, false)) {
            Long source = fixture.addVersion(fixture.addDocument(userId, "RESUME", "출발"), 1, null, null);
            Long attached = fixture.attach(applicationId, "RESUME", source);
            Long sharedDocument = fixture.addDocument(userId, "RESUME", "반영");
            Long sharedVersion = fixture.addVersion(sharedDocument, 1, null, null);
            Long sharedFile = fixture.fileIdOf(sharedVersion);
            fixture.addApplicationVersion(attached, 2, sharedFile);
            Runnable delete = () -> deleteService.deleteVersion(userId, sharedDocument, sharedVersion);
            Runnable detach = () -> detach(attached, sharedFile);

            Object second = deleteFirst ? overlap(delete, detach) : overlap(detach, delete);

            assertThat(second).isEqualTo("OK");
            assertThat(fixture.fileExists(sharedFile)).isFalse();
            assertThat(fixture.fileExists(fixture.fileIdOf(source))).isTrue();
        }
    }

    @Test
    @DisplayName("붙이는 중에 그 버전을 지우면 409 이고, 버전과 파일이 남는다")
    void attachThenDelete() throws Exception {
        assertThat(overlap(this::attach, () -> deleteVersion(v1))).isEqualTo(ErrorCode.VERSION_ATTACHED);

        assertThat(attachedCount()).isEqualTo(1);
        assertThat(fixture.fileExists(fixture.fileIdOf(v1))).isTrue();
    }

    @Test
    @DisplayName("지우는 중에 그 버전을 붙이면 붙이기가 404 이고, 버전과 파일은 지워진다")
    void deleteThenAttach() throws Exception {
        assertThat(overlap(() -> deleteVersion(v1), this::attach)).isEqualTo(ErrorCode.NOT_FOUND);

        assertThat(attachedCount()).isZero();
        assertThat(fixture.count("stored_files")).isZero();
    }

    @Test
    @DisplayName("베이스를 동시에 두 번 정하면 나중 것 하나만 남는다. 처음 정할 때도, 바꿀 때도 같다")
    void setBaseTwice() throws Exception {
        Long v2 = fixture.addVersion(documentId, 2, null, null);
        fixture.addReview(v1, "AI");
        fixture.addReview(v2, "AI");

        assertThat(overlap(() -> setBase(v1), () -> setBase(v2))).isEqualTo("OK");
        assertThat(baseVersionIds()).containsExactly(v2);

        assertThat(overlap(() -> setBase(v2), () -> setBase(v1))).isEqualTo("OK");
        assertThat(baseVersionIds()).containsExactly(v1);
    }

    @Test
    @DisplayName("베이스로 정하는 중에 그 버전을 지우면 409 이고 베이스가 남는다")
    void setBaseThenDeleteVersion() throws Exception {
        fixture.addReview(v1, "AI");

        assertThat(overlap(() -> setBase(v1), () -> deleteVersion(v1))).isEqualTo(ErrorCode.VERSION_IS_BASE);

        assertThat(baseVersionIds()).containsExactly(v1);
    }

    @Test
    @DisplayName("버전이나 문서를 지우는 중에 그 버전을 베이스로 정하면 404 이고 베이스가 생기지 않는다")
    void deleteThenSetBase() throws Exception {
        Long v2 = fixture.addVersion(documentId, 2, null, null);
        fixture.addReview(v1, "AI");
        fixture.addReview(v2, "AI");

        assertThat(overlap(() -> deleteVersion(v1), () -> setBase(v1))).isEqualTo(ErrorCode.NOT_FOUND);
        assertThat(overlap(() -> deleteService.deleteDocument(userId, documentId), () -> setBase(v2)))
                .isEqualTo(ErrorCode.NOT_FOUND);

        assertThat(baseVersionIds()).isEmpty();
    }

    @Test
    @DisplayName("베이스로 정하는 중에 문서를 지우면 비워진 종류를 알려 주고 베이스가 사라진다")
    void setBaseThenDeleteDocument() throws Exception {
        fixture.addReview(v1, "AI");
        AtomicReference<DocType> cleared = new AtomicReference<>();

        Object second = overlap(
                () -> setBase(v1),
                () -> cleared.set(
                        deleteService.deleteDocument(userId, documentId).clearedBaseType()));

        assertThat(second).isEqualTo("OK");
        assertThat(cleared.get()).isEqualTo(DocType.RESUME);
        assertThat(baseVersionIds()).isEmpty();
    }

    @Test
    @DisplayName("새 버전을 올리는 중에 이름을 바꿔도 새 이름과 새 버전 번호가 모두 남는다")
    void renameDuringUpload() throws Exception {
        try (ExecutorService executor = Executors.newSingleThreadExecutor()) {
            AtomicReference<Future<?>> renaming = new AtomicReference<>();
            transactionTemplate.executeWithoutResult(tx -> {
                // 업로드 트랜잭션처럼 잠그고 문서를 읽어 번호를 올린다. 저장은 커밋할 때 된다
                storedFileRepository.lockUser(userId);
                documentRepository
                        .findByIdAndUserId(documentId, userId)
                        .orElseThrow()
                        .nextVersionNo();
                Future<?> future = executor.submit(() -> documentService.rename(userId, documentId, "새 이름"));
                renaming.set(future);
                try {
                    future.get(700, TimeUnit.MILLISECONDS);
                } catch (TimeoutException e) {
                    // 업로드가 끝나기를 기다리는 중이다
                } catch (Exception e) {
                    throw new IllegalStateException(e);
                }
            });
            renaming.get().get(20, TimeUnit.SECONDS);
        }

        assertThat(jdbc.queryForMap("select name, last_version_no from documents where id = ?", documentId))
                .isEqualTo(Map.of("name", "새 이름", "last_version_no", 1));
    }

    /**
     * first 를 끝내고 커밋하기 전에 second 를 다른 스레드에서 시작한다. second 가 기다리는지 본 뒤 first 를 커밋한다.
     *
     * @return second 의 결과. 성공이면 "OK", BusinessException 이면 에러 코드
     */
    private Object overlap(Runnable first, Runnable second) throws Exception {
        try (ExecutorService executor = Executors.newSingleThreadExecutor()) {
            AtomicReference<Future<Object>> running = new AtomicReference<>();
            transactionTemplate.executeWithoutResult(tx -> {
                first.run();
                Future<Object> future = executor.submit(() -> {
                    try {
                        second.run();
                        return "OK";
                    } catch (BusinessException e) {
                        return e.getErrorCode();
                    }
                });
                running.set(future);
                assertThatThrownBy(() -> future.get(700, TimeUnit.MILLISECONDS))
                        .as("앞의 일이 끝날 때까지 기다려야 한다")
                        .isInstanceOf(TimeoutException.class);
            });
            return running.get().get(20, TimeUnit.SECONDS);
        }
    }

    private void setBase(Long versionId) {
        baseDocumentService.set(userId, DocType.RESUME, versionId);
    }

    private List<Long> baseVersionIds() {
        return jdbc.queryForList(
                "select document_version_id from base_documents where user_id = ?", Long.class, userId);
    }

    private void deleteVersion(Long versionId) {
        deleteService.deleteVersion(userId, documentId, versionId);
    }

    // 붙이기와 떼기는 지원 담당의 일이라 약속(회원 잠금이 첫 조회)만 지켜 SQL 로 흉내 낸다

    private void attach() {
        transactionTemplate.executeWithoutResult(tx -> {
            storedFileRepository.lockUser(userId);
            if (jdbc.queryForList("select id from document_versions where id = ?", v1)
                    .isEmpty()) {
                throw new BusinessException(ErrorCode.NOT_FOUND);
            }
            fixture.attach(applicationId, "RESUME", v1);
        });
    }

    private void detach(Long attached, Long fileId) {
        transactionTemplate.executeWithoutResult(tx -> {
            storedFileRepository.lockUser(userId);
            jdbc.update("delete from application_documents where id = ?", attached);
            cleaner.deleteUnused(List.of(fileId));
        });
    }

    private int attachedCount() {
        return jdbc.queryForObject(
                "select count(*) from application_documents where application_id = ?", Integer.class, applicationId);
    }
}
