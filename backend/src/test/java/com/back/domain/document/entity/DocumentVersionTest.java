package com.back.domain.document.entity;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.back.domain.document.repository.DocumentRepository;
import com.back.domain.document.repository.DocumentVersionRepository;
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

/** DocumentVersion 엔티티가 실제 MySQL 의 document_versions 테이블과 맞는지 확인한다. */
@IntegrationTest
@Transactional
class DocumentVersionTest {

    @Autowired
    private StoredFileRepository storedFileRepository;

    @Autowired
    private DocumentRepository documentRepository;

    @Autowired
    private DocumentVersionRepository documentVersionRepository;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private EntityManager em;

    private Long userId;
    private StoredFile file;
    private Document document;

    @BeforeEach
    void setUp() {
        // users 는 다른 담당의 테이블이라 엔티티 없이 SQL 로 한 줄 넣는다.
        jdbcTemplate.update("insert into users (email, nickname) values ('doc-test@example.com', '문서테스트')");
        userId = jdbcTemplate.queryForObject("select last_insert_id()", Long.class);
        file = storedFileRepository.save(
                StoredFile.extracted(userId, "key-1", "resume.pdf", 1024, "application/pdf", "뽑은 글자"));
        document = documentRepository.save(new Document(userId, DocType.RESUME, "이력서"));
    }

    @Test
    @DisplayName("버전을 저장하고 문서, 파일과 함께 다시 읽는다")
    void saveAndRead() {
        DocumentVersion saved =
                documentVersionRepository.save(new DocumentVersion(document, document.nextVersionNo(), file, "첫 버전"));
        em.flush();
        em.clear();

        DocumentVersion found =
                documentVersionRepository.findById(saved.getId()).orElseThrow();
        assertThat(found.getVersionNo()).isEqualTo(1);
        assertThat(found.getMemo()).isEqualTo("첫 버전");
        assertThat(found.getCreatedAt()).isNotNull();
        assertThat(found.getDocument().getName()).isEqualTo("이력서");
        assertThat(found.getStoredFile().getStorageKey()).isEqualTo("key-1");
    }

    @Test
    @DisplayName("한 문서에 같은 버전 번호를 두 번 넣을 수 없다")
    void duplicateVersionNoIsRejected() {
        documentVersionRepository.saveAndFlush(new DocumentVersion(document, 1, file, null));

        assertThatThrownBy(() -> documentVersionRepository.saveAndFlush(new DocumentVersion(document, 1, file, null)))
                .isInstanceOf(DataIntegrityViolationException.class);
    }

    @Test
    @DisplayName("버전을 지워도 남은 번호는 그대로이고, 지운 번호를 다시 쓰지 않는다")
    void deletedVersionNoIsNotReused() {
        DocumentVersion first =
                documentVersionRepository.save(new DocumentVersion(document, document.nextVersionNo(), file, null));
        DocumentVersion second =
                documentVersionRepository.save(new DocumentVersion(document, document.nextVersionNo(), file, null));

        documentVersionRepository.delete(second);
        documentVersionRepository.flush();

        assertThat(first.getVersionNo()).isEqualTo(1);
        assertThat(document.nextVersionNo()).isEqualTo(3);
    }

    @Test
    @DisplayName("버전을 지워도 파일은 남는다")
    void deletingVersionKeepsFile() {
        DocumentVersion version = documentVersionRepository.saveAndFlush(new DocumentVersion(document, 1, file, null));

        documentVersionRepository.delete(version);
        documentVersionRepository.flush();
        em.clear();

        assertThat(storedFileRepository.findById(file.getId())).isPresent();
    }

    @Test
    @DisplayName("버전이 가리키는 파일은 지울 수 없다")
    void fileUsedByVersionCannotBeDeleted() {
        documentVersionRepository.saveAndFlush(new DocumentVersion(document, 1, file, null));
        em.clear(); // 메모리에 남은 버전을 비워서 DB 의 RESTRICT 가 막는지 본다

        assertThatThrownBy(() -> {
                    storedFileRepository.deleteById(file.getId());
                    storedFileRepository.flush();
                })
                .isInstanceOf(DataIntegrityViolationException.class);
    }
}
