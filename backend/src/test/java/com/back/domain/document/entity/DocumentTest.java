package com.back.domain.document.entity;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.back.domain.document.repository.DocumentRepository;
import com.back.support.IntegrationTest;
import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;

/** Document 엔티티가 실제 MySQL 의 documents 테이블과 맞는지 확인한다. */
@IntegrationTest
@Transactional
class DocumentTest {

    @Autowired
    private DocumentRepository documentRepository;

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
    @DisplayName("문서를 저장하고 다시 읽는다. 버전 번호 카운터는 0 에서 시작한다")
    void saveAndRead() {
        Document saved = documentRepository.save(new Document(userId, DocType.COVER_LETTER, "자기소개서"));
        em.flush();
        em.clear();

        Document found = documentRepository.findById(saved.getId()).orElseThrow();
        assertThat(found.getUserId()).isEqualTo(userId);
        assertThat(found.getDocType()).isEqualTo(DocType.COVER_LETTER);
        assertThat(found.getName()).isEqualTo("자기소개서");
        assertThat(found.getLastVersionNo()).isZero();
        assertThat(found.getCreatedAt()).isNotNull();
    }

    @Test
    @DisplayName("버전 번호는 1 부터 하나씩 올라가고 DB 에 남는다")
    void nextVersionNo() {
        Document document = documentRepository.save(new Document(userId, DocType.RESUME, "이력서"));

        assertThat(document.nextVersionNo()).isEqualTo(1);
        assertThat(document.nextVersionNo()).isEqualTo(2);
        em.flush();
        em.clear();

        Document found = documentRepository.findById(document.getId()).orElseThrow();
        assertThat(found.getLastVersionNo()).isEqualTo(2);
        assertThat(found.nextVersionNo()).isEqualTo(3);
    }

    @Test
    @DisplayName("이름이 100자를 넘으면 저장되지 않는다")
    void nameOver100IsRejected() {
        documentRepository.saveAndFlush(new Document(userId, DocType.ETC, "가".repeat(100)));

        assertThatThrownBy(() -> documentRepository.saveAndFlush(new Document(userId, DocType.ETC, "가".repeat(101))))
                .isInstanceOf(DataIntegrityViolationException.class);
    }
}
