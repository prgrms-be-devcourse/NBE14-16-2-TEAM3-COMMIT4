package com.back.domain.document.support;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.PreparedStatement;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.stream.Stream;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.jdbc.support.KeyHolder;

/** 문서 API 테스트의 준비와 정리. 업로드는 스스로 커밋하므로 @Transactional 대신 직접 지운다. */
public class DocumentFixture {

    public static final long MB = 1024 * 1024;

    private final JdbcTemplate jdbc;
    private final Path folder;
    private final List<Path> filesBefore;
    private final List<Long> userIds = new ArrayList<>();
    private final List<Long> companyIds = new ArrayList<>();
    private final List<String> storageKeys = new ArrayList<>();

    public DocumentFixture(JdbcTemplate jdbc, String folder) throws IOException {
        this.jdbc = jdbc;
        this.folder = Path.of(folder);
        this.filesBefore = list();
    }

    /** 사용자 테이블은 다른 담당 것이라 엔티티 없이 SQL 로 넣는다. */
    public Long createUser() {
        String email = UUID.randomUUID() + "@example.com";
        jdbc.update("insert into users (email, nickname) values (?, '문서테스트')", email);
        Long userId = jdbc.queryForObject("select id from users where email = ?", Long.class, email);
        userIds.add(userId);
        return userId;
    }

    /** 실제 파일 없이 용량만 차지하는 행을 넣는다. 파일 하나는 30MB 까지라서 나눠 넣는다. */
    public void useStorage(Long userId, long bytes) {
        for (long left = bytes; left > 0; left -= 30 * MB) {
            jdbc.update(
                    "insert into stored_files (user_id, storage_key, original_name, size_bytes, mime_type, extract_status)"
                            + " values (?, ?, 'filler.pdf', ?, 'application/pdf', 'FAILED')",
                    userId,
                    UUID.randomUUID().toString(),
                    Math.min(left, 30 * MB));
        }
    }

    /** 업로드를 거치지 않고 문서 행만 넣는다. 버전은 addVersion 으로 붙인다. */
    public Long addDocument(Long userId, String docType, String name) {
        return insert("insert into documents (user_id, doc_type, name) values (?, ?, ?)", userId, docType, name);
    }

    /** 파일 행과 버전 행을 넣는다. text 가 null 이면 추출에 실패한 파일이다. 파일 이름은 v번호.pdf, 크기는 100 이다. */
    public Long addVersion(Long documentId, int versionNo, String memo, String text) {
        String storageKey = newStorageKey();
        Long fileId = insert(
                "insert into stored_files"
                        + " (user_id, storage_key, original_name, size_bytes, mime_type, extracted_text, extract_status)"
                        + " select user_id, ?, ?, 100, 'application/pdf', ?, ? from documents where id = ?",
                storageKey,
                "v" + versionNo + ".pdf",
                text,
                text == null ? "FAILED" : "SUCCESS",
                documentId);
        return addVersionWithFile(documentId, versionNo, memo, fileId);
    }

    /** 이미 있는 파일 행을 함께 쓰는 버전을 넣는다. */
    public Long addVersionWithFile(Long documentId, int versionNo, String memo, Long fileId) {
        return insert(
                "insert into document_versions (document_id, version_no, stored_file_id, memo) values (?, ?, ?, ?)",
                documentId,
                versionNo,
                fileId,
                memo);
    }

    /** 아무도 안 쓰는 파일 행을 넣는다. 크기는 100 이다. */
    public Long addFile(Long userId) {
        return insert(
                "insert into stored_files (user_id, storage_key, original_name, size_bytes, mime_type, extract_status)"
                        + " values (?, ?, 'file.pdf', 100, 'application/pdf', 'FAILED')",
                userId,
                newStorageKey());
    }

    public Long fileIdOf(Long versionId) {
        return jdbc.queryForObject("select stored_file_id from document_versions where id = ?", Long.class, versionId);
    }

    public String storageKeyOf(Long fileId) {
        return jdbc.queryForObject("select storage_key from stored_files where id = ?", String.class, fileId);
    }

    /** 파일 행의 실제 파일을 폴더에 만든다. */
    public Path writeFile(Long fileId) throws IOException {
        return Files.writeString(folder.resolve(storageKeyOf(fileId)), "내용");
    }

    /** 그 파일 행이 남아 있는지. */
    public boolean fileExists(Long fileId) {
        return jdbc.queryForObject("select count(*) from stored_files where id = ?", Integer.class, fileId) == 1;
    }

    /** 실제 파일을 지우라고 적혀 있는지. */
    public boolean isDeletionRequested(String storageKey) {
        return jdbc.queryForObject(
                        "select count(*) from file_deletions where storage_key = ?", Integer.class, storageKey)
                == 1;
    }

    private String newStorageKey() {
        String storageKey = UUID.randomUUID().toString();
        storageKeys.add(storageKey);
        return storageKey;
    }

    /** 저장된 검토 결과를 넣는다. method 는 AI 나 MANUAL 이다. */
    public Long addReview(Long versionId, String method) {
        return insert(
                "insert into normalized_documents (document_version_id, method) values (?, ?)", versionId, method);
    }

    public void setBase(Long userId, String docType, Long versionId) {
        jdbc.update(
                "insert into base_documents (user_id, doc_type, document_version_id) values (?, ?, ?)",
                userId,
                docType,
                versionId);
    }

    /** 회사와 공고를 새로 만들고 그 공고의 지원을 넣는다. 다른 담당의 테이블이라 SQL 로 넣는다. */
    public Long addApplication(Long userId, String companyName, String postingTitle, String status) {
        Long companyId = insert("insert into companies (name) values (?)", companyName);
        companyIds.add(companyId);
        Long postingId = insert(
                "insert into job_postings (company_id, source_type, title, source_url) values (?, 'CRAWLED', ?, ?)",
                companyId,
                postingTitle,
                "https://example.com/" + UUID.randomUUID());
        return insert(
                "insert into applications (user_id, posting_id, status) values (?, ?, ?)", userId, postingId, status);
    }

    /** 요건 정리가 끝난 공고를 새 회사와 함께 넣는다. ownerUserId 가 있으면 그 사용자가 가져온 공고다. */
    public Long addPosting(Long ownerUserId, String companyName, String postingTitle) {
        Long companyId = insert("insert into companies (name) values (?)", companyName);
        companyIds.add(companyId);
        return insert(
                "insert into job_postings (company_id, owner_user_id, source_type, title, source_url, requirement_status)"
                        + " values (?, ?, ?, ?, ?, 'DONE')",
                companyId,
                ownerUserId,
                ownerUserId == null ? "CRAWLED" : "USER",
                postingTitle,
                "https://example.com/" + UUID.randomUUID());
    }

    /** 있는 공고의 지원을 넣는다. */
    public Long addApplication(Long userId, Long postingId) {
        return insert("insert into applications (user_id, posting_id) values (?, ?)", userId, postingId);
    }

    public Long attach(Long applicationId, String docType, Long versionId) {
        return insert(
                "insert into application_documents (application_id, doc_type, source_version_id) values (?, ?, ?)",
                applicationId,
                docType,
                versionId);
    }

    /** 붙인 문서(attach 의 결과)에 공고 안 버전을 더한다. 번호는 2부터다. */
    public Long addApplicationVersion(Long applicationDocumentId, int versionNo, Long fileId) {
        return insert(
                "insert into application_document_versions (application_document_id, version_no, stored_file_id)"
                        + " values (?, ?, ?)",
                applicationDocumentId,
                versionNo,
                fileId);
    }

    /** 제출 기록을 남긴다. */
    public void submit(Long applicationId, String docType, Long fileId) {
        Long historyId = insert(
                "insert into application_status_histories (application_id, status) values (?, 'APPLIED')",
                applicationId);
        jdbc.update(
                "insert into submitted_documents (status_history_id, doc_type, stored_file_id, version_label)"
                        + " values (?, ?, ?, '이력서 v1')",
                historyId,
                docType,
                fileId);
    }

    /** 행 하나를 넣고 만들어진 id 를 준다. */
    public Long insert(String sql, Object... values) {
        KeyHolder key = new GeneratedKeyHolder();
        jdbc.update(
                connection -> {
                    PreparedStatement statement = connection.prepareStatement(sql, Statement.RETURN_GENERATED_KEYS);
                    for (int i = 0; i < values.length; i++) {
                        statement.setObject(i + 1, values[i]);
                    }
                    return statement;
                },
                key);
        return key.getKey().longValue();
    }

    /** 이 테스트가 만든 사용자의 행만 센다. table 에는 user_id 칸이 있어야 한다. */
    public int count(String table) {
        int count = 0;
        for (Long userId : userIds) {
            count += jdbc.queryForObject("select count(*) from " + table + " where user_id = ?", Integer.class, userId);
        }
        return count;
    }

    /** 이 테스트가 시작된 뒤에 생긴 파일. */
    public List<Path> files() throws IOException {
        return list().stream().filter(file -> !filesBefore.contains(file)).toList();
    }

    /** 이 테스트가 만든 사용자와 그 사용자의 데이터만 지운다. DB 와 폴더는 다른 테스트와 함께 쓴다. */
    public void clean() throws IOException {
        for (Long userId : userIds) {
            // 지원에 붙인 버전은 지울 수 없어서(RESTRICT) 모든 사용자의 지원부터 지운다
            jdbc.update("delete from applications where user_id = ?", userId);
        }
        for (Long userId : userIds) {
            // 버전이 가리키는 파일 행은 지울 수 없어서(RESTRICT) 문서부터 지운다
            jdbc.update("delete from documents where user_id = ?", userId);
            jdbc.update("delete from users where id = ?", userId);
        }
        for (Long companyId : companyIds) {
            jdbc.update("delete from job_postings where company_id = ?", companyId);
            jdbc.update("delete from companies where id = ?", companyId);
        }
        // file_deletions 에는 회원 칸이 없어서 이 테스트가 만든 storage_key 로 지운다
        for (String storageKey : storageKeys) {
            jdbc.update("delete from file_deletions where storage_key = ?", storageKey);
        }
        for (Path file : files()) {
            jdbc.update(
                    "delete from file_deletions where storage_key = ?",
                    file.getFileName().toString());
            Files.delete(file);
        }
    }

    private List<Path> list() throws IOException {
        try (Stream<Path> files = Files.list(folder)) {
            return files.toList();
        }
    }
}
