package com.back.domain.document.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.back.domain.document.repository.StoredFileRepository;
import com.back.domain.document.support.DocumentFixture;
import com.back.support.IntegrationTest;
import java.util.List;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.IllegalTransactionStateException;
import org.springframework.transaction.support.TransactionTemplate;

/** 안 쓰는 파일 정리. 지원에서 문서 떼기와 바꾸기는 지원 담당의 일이라 여기서는 SQL 로 흉내 낸다. */
@IntegrationTest
class StoredFileCleanerTest {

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
    private Long sourceVersion;
    private Long applicationId;
    private Long attached;

    /** 내 문서 v1 을 지원 하나에 붙인 상태로 시작한다. */
    @BeforeEach
    void setUp(@Value("${app.storage.path}") String folder) throws Exception {
        fixture = new DocumentFixture(jdbc, folder);
        userId = fixture.createUser();
        documentId = fixture.addDocument(userId, "RESUME", "이력서");
        sourceVersion = fixture.addVersion(documentId, 1, null, "본문");
        applicationId = fixture.addApplication(userId, "회사", "공고", "PREPARING");
        attached = fixture.attach(applicationId, "RESUME", sourceVersion);
    }

    @AfterEach
    void tearDown() throws Exception {
        fixture.clean();
    }

    @Test
    @DisplayName("트랜잭션 없이 부르면 예외가 나고 아무것도 지우지 않는다")
    void needsTransaction() {
        Long unused = fixture.addFile(userId);

        assertThatThrownBy(() -> cleaner.deleteUnused(List.of(unused)))
                .isInstanceOf(IllegalTransactionStateException.class);

        assertThat(fixture.fileExists(unused)).isTrue();
    }

    @Test
    @DisplayName("빈 목록이면 아무것도 하지 않고, 받지 않은 파일은 안 쓰여도 건드리지 않는다")
    void onlyGivenFiles() {
        Long notGiven = fixture.addFile(userId);
        Long given = fixture.addFile(userId);

        transactionTemplate.executeWithoutResult(tx -> {
            cleaner.deleteUnused(List.of());
            cleaner.deleteUnused(List.of(given, given));
        });

        assertThat(fixture.fileExists(given)).isFalse();
        assertThat(fixture.fileExists(notGiven)).isTrue();
    }

    @Test
    @DisplayName("떼면 이 공고 안 버전만 쓰던 파일만 정리한다. 내 문서, 다른 지원, 제출본이 쓰는 파일은 남는다")
    void detach() {
        Files files = addApplicationVersions();

        detachDocument();

        assertCleaned(files);
        assertThat(count("application_documents", "application_id", applicationId))
                .isZero();
        assertThat(count("document_versions", "id", sourceVersion)).isEqualTo(1);
    }

    @Test
    @DisplayName("바꾸면 새로 붙인 버전의 파일도 남고, 그 밖에는 떼기와 같다")
    void replace() {
        Files files = addApplicationVersions();
        Long newVersion = fixture.addVersion(documentId, 2, null, "새 본문");

        transactionTemplate.executeWithoutResult(tx -> {
            storedFileRepository.lockUser(userId);
            List<Long> fileIds = applicationFileIds();
            jdbc.update("delete from application_document_versions where application_document_id = ?", attached);
            jdbc.update(
                    "update application_documents set source_version_id = ?, last_version_no = 1 where id = ?",
                    newVersion,
                    attached);
            cleaner.deleteUnused(fileIds);
        });

        assertCleaned(files);
        assertThat(fixture.fileExists(fixture.fileIdOf(newVersion))).isTrue();
        assertThat(count("application_documents", "source_version_id", newVersion))
                .isEqualTo(1);
    }

    @Test
    @DisplayName("떼기가 롤백되면 공고 안 버전과 파일이 그대로다")
    void detachRollback() {
        Long fileId = fixture.addFile(userId);
        String storageKey = fixture.storageKeyOf(fileId);
        fixture.addApplicationVersion(attached, 2, fileId);

        transactionTemplate.executeWithoutResult(tx -> {
            detachDocument();
            assertThat(fixture.fileExists(fileId)).isFalse();
            tx.setRollbackOnly();
        });

        assertThat(fixture.fileExists(fileId)).isTrue();
        assertThat(fixture.isDeletionRequested(storageKey)).isFalse();
        assertThat(applicationFileIds()).containsExactly(fileId);
    }

    /** 이 공고 안 버전이 쓰는 파일 넷. 앞의 하나만 여기서만 쓰고, 나머지는 다른 곳도 함께 쓴다. */
    private record Files(Long onlyHere, String onlyHereKey, Long myDocument, Long otherApplication, Long submitted) {}

    private Files addApplicationVersions() {
        Long onlyHere = fixture.addFile(userId);
        Long myDocument = fixture.addFile(userId);
        fixture.addVersionWithFile(fixture.addDocument(userId, "RESUME", "베이스에 반영"), 1, null, myDocument);
        Long otherApplication = fixture.addFile(userId);
        Long otherAttached =
                fixture.attach(fixture.addApplication(userId, "회사2", "공고2", "PREPARING"), "RESUME", sourceVersion);
        fixture.addApplicationVersion(otherAttached, 2, otherApplication);
        Long submitted = fixture.addFile(userId);
        fixture.submit(applicationId, "RESUME", submitted);

        int versionNo = 2;
        for (Long fileId : List.of(onlyHere, myDocument, otherApplication, submitted)) {
            fixture.addApplicationVersion(attached, versionNo++, fileId);
        }
        return new Files(onlyHere, fixture.storageKeyOf(onlyHere), myDocument, otherApplication, submitted);
    }

    private void assertCleaned(Files files) {
        assertThat(applicationFileIds()).isEmpty();
        assertThat(fixture.fileExists(files.onlyHere())).isFalse();
        assertThat(fixture.isDeletionRequested(files.onlyHereKey())).isTrue();
        for (Long kept : List.of(
                files.myDocument(), files.otherApplication(), files.submitted(), fixture.fileIdOf(sourceVersion))) {
            assertThat(fixture.fileExists(kept)).isTrue();
            assertThat(fixture.isDeletionRequested(fixture.storageKeyOf(kept))).isFalse();
        }
    }

    private void detachDocument() {
        transactionTemplate.executeWithoutResult(tx -> {
            storedFileRepository.lockUser(userId);
            List<Long> fileIds = applicationFileIds();
            jdbc.update("delete from application_documents where id = ?", attached);
            cleaner.deleteUnused(fileIds);
        });
    }

    private List<Long> applicationFileIds() {
        return jdbc.queryForList(
                "select stored_file_id from application_document_versions where application_document_id = ?",
                Long.class,
                attached);
    }

    private int count(String table, String column, Long value) {
        return jdbc.queryForObject("select count(*) from " + table + " where " + column + " = ?", Integer.class, value);
    }
}
