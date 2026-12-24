package com.back.domain.application.entity;

import com.back.domain.document.entity.DocType;
import com.back.domain.document.entity.DocumentVersion;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.FetchType;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

@Getter
@Entity
@Table(
        name = "application_documents",
        uniqueConstraints =
                @UniqueConstraint(
                        name = "uk_application_documents_type",
                        columnNames = {"application_id", "doc_type"}))
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class ApplicationDocument {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "application_id", nullable = false)
    private Application application;

    @Enumerated(EnumType.STRING)
    @JdbcTypeCode(SqlTypes.VARCHAR)
    @Column(name = "doc_type", nullable = false, length = 15)
    private DocType docType;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "source_version_id", nullable = false)
    private DocumentVersion sourceVersion;

    @Column(name = "last_version_no", nullable = false)
    private int lastVersionNo;

    public ApplicationDocument(Application application, DocType docType, DocumentVersion sourceVersion) {
        this.application = application;
        this.docType = docType;
        this.sourceVersion = sourceVersion;
        // JPA 는 DB 기본값을 쓰지 않는다.
        this.lastVersionNo = 1;
    }

    public int nextVersionNo() {
        return ++lastVersionNo;
    }

    public void replaceSource(DocumentVersion sourceVersion) {
        this.sourceVersion = sourceVersion;
        this.lastVersionNo = 1;
    }
}
