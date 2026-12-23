package com.back.domain.document.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.FetchType;
import jakarta.persistence.Id;
import jakarta.persistence.IdClass;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

/**
 * 베이스 문서. 사용자와 문서 종류마다 한 줄뿐이라 (userId, docType) 이 기본 키다.
 *
 * <p>ETC 는 베이스가 될 수 없고 DB 의 CHECK 가 막는다.
 */
@Getter
@Entity
@Table(name = "base_documents")
@IdClass(BaseDocumentId.class)
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class BaseDocument {

    // users 는 다른 담당의 테이블이라 엔티티 대신 id 값만 들고 있는다.
    @Id
    @Column(name = "user_id", nullable = false)
    private Long userId;

    @Id
    @Enumerated(EnumType.STRING)
    @JdbcTypeCode(SqlTypes.VARCHAR)
    @Column(name = "doc_type", nullable = false, length = 15)
    private DocType docType;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "document_version_id", nullable = false)
    private DocumentVersion documentVersion;

    public BaseDocument(Long userId, DocType docType, DocumentVersion documentVersion) {
        this.userId = userId;
        this.docType = docType;
        this.documentVersion = documentVersion;
    }
}
