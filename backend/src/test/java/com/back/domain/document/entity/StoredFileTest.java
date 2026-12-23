package com.back.domain.document.entity;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.back.domain.document.repository.StoredFileRepository;
import com.back.support.IntegrationTest;
import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;

/** StoredFile 엔티티가 실제 MySQL 의 stored_files 테이블과 맞는지 확인한다. */
@IntegrationTest
@Transactional
class StoredFileTest {

    private static final long MAX_FILE_BYTES = 31_457_280L; // 30MB

    @Autowired
    private StoredFileRepository storedFileRepository;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private EntityManager em;

    private Long userId;

    @BeforeEach
    void setUp() {
        // users 는 다른 담당의 테이블이라 엔티티 없이 SQL 로 한 줄 넣는다.
        jdbcTemplate.update("insert into users (email, nickname) values ('doc-test@example.com', '문서테스트')");
        userId = jdbcTemplate.queryForObject("select last_insert_id()", Long.class);
    }

    @Test
    @DisplayName("파일 정보를 저장하고 다시 읽는다")
    void saveAndRead() {
        StoredFile saved = storedFileRepository.save(file("key-1", 1024));
        em.flush();
        em.clear();

        StoredFile found = storedFileRepository.findById(saved.getId()).orElseThrow();
        assertThat(found.getUserId()).isEqualTo(userId);
        assertThat(found.getStorageKey()).isEqualTo("key-1");
        assertThat(found.getOriginalName()).isEqualTo("resume.pdf");
        assertThat(found.getSizeBytes()).isEqualTo(1024);
        assertThat(found.getMimeType()).isEqualTo("application/pdf");
        assertThat(found.getExtractedText()).isEqualTo("뽑은 글자");
        assertThat(found.getExtractStatus()).isEqualTo(ExtractStatus.SUCCESS);
        assertThat(found.getUploadedAt()).isNotNull();
    }

    @Test
    @DisplayName("글자를 뽑지 못한 파일은 뽑은 글자 없이 저장된다")
    void saveWithoutExtractedText() {
        StoredFile saved = storedFileRepository.save(
                StoredFile.extractFailed(userId, "key-1", "scan.pdf", 1024, "application/pdf"));
        em.flush();
        em.clear();

        StoredFile found = storedFileRepository.findById(saved.getId()).orElseThrow();
        assertThat(found.getExtractedText()).isNull();
        assertThat(found.getExtractStatus()).isEqualTo(ExtractStatus.FAILED);
    }

    @Test
    @DisplayName("추출에 성공했다면서 뽑은 글자가 없으면 만들 수 없다")
    void extractedWithoutTextIsRejected() {
        assertThatThrownBy(() -> StoredFile.extracted(userId, "key-1", "resume.pdf", 1024, "application/pdf", null))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    @DisplayName("30MB 까지는 저장되고, 1바이트라도 넘으면 저장되지 않는다")
    void fileOver30MbIsRejected() {
        storedFileRepository.saveAndFlush(file("key-ok", MAX_FILE_BYTES));

        assertThatThrownBy(() -> storedFileRepository.saveAndFlush(file("key-big", MAX_FILE_BYTES + 1)))
                .isInstanceOf(DataIntegrityViolationException.class);
    }

    @Test
    @DisplayName("같은 저장 위치(storageKey)를 두 번 쓸 수 없다")
    void duplicateStorageKeyIsRejected() {
        storedFileRepository.saveAndFlush(file("key-1", 1024));

        assertThatThrownBy(() -> storedFileRepository.saveAndFlush(file("key-1", 2048)))
                .isInstanceOf(DataIntegrityViolationException.class);
    }

    private StoredFile file(String storageKey, long sizeBytes) {
        return StoredFile.extracted(userId, storageKey, "resume.pdf", sizeBytes, "application/pdf", "뽑은 글자");
    }
}
