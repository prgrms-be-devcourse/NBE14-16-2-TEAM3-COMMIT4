package com.back.domain.document.entity;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.back.domain.document.repository.BaseDocumentRepository;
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

/** BaseDocument 엔티티가 실제 MySQL 의 base_documents 테이블과 맞는지 확인한다. */
@IntegrationTest
@Transactional
class BaseDocumentTest {

    @Autowired
    private StoredFileRepository storedFileRepository;

    @Autowired
    private DocumentRepository documentRepository;

    @Autowired
    private DocumentVersionRepository documentVersionRepository;

    @Autowired
    private BaseDocumentRepository baseDocumentRepository;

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
    @DisplayName("베이스 문서를 저장하고 사용자와 종류로 다시 읽는다")
    void saveAndRead() {
        DocumentVersion version = version(DocType.RESUME, "key-1");
        baseDocumentRepository.save(new BaseDocument(userId, DocType.RESUME, version));
        em.flush();
        em.clear();

        BaseDocument found = baseDocumentRepository
                .findById(new BaseDocumentId(userId, DocType.RESUME))
                .orElseThrow();
        assertThat(found.getDocumentVersion().getId()).isEqualTo(version.getId());
        assertThat(baseDocumentRepository.findById(new BaseDocumentId(userId, DocType.PORTFOLIO)))
                .isEmpty();
    }

    @Test
    @DisplayName("기타(ETC) 문서는 베이스가 될 수 없다")
    void etcCannotBeBase() {
        DocumentVersion version = version(DocType.ETC, "key-1");

        assertThatThrownBy(() -> baseDocumentRepository.saveAndFlush(new BaseDocument(userId, DocType.ETC, version)))
                .isInstanceOf(DataIntegrityViolationException.class);
    }

    private DocumentVersion version(DocType docType, String storageKey) {
        StoredFile file = storedFileRepository.save(
                StoredFile.extracted(userId, storageKey, "file.pdf", 1024, "application/pdf", "뽑은 글자"));
        Document document = documentRepository.save(new Document(userId, docType, "문서"));
        return documentVersionRepository.save(new DocumentVersion(document, document.nextVersionNo(), file, null));
    }
}
