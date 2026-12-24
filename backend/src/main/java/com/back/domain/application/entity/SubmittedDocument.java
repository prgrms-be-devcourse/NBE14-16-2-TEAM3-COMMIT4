package com.back.domain.application.entity;

import com.back.domain.document.entity.DocType;
import com.back.domain.document.entity.StoredFile;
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

@Getter
@Entity
@Table(name = "submitted_documents")
@IdClass(SubmittedDocumentId.class)
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class SubmittedDocument {

    @Id
    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "status_history_id", nullable = false)
    private ApplicationStatusHistory statusHistory;

    @Id
    @Enumerated(EnumType.STRING)
    @JdbcTypeCode(SqlTypes.VARCHAR)
    @Column(name = "doc_type", nullable = false, length = 15)
    private DocType docType;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "stored_file_id", nullable = false)
    private StoredFile storedFile;

    @Column(name = "version_label", nullable = false, length = 50)
    private String versionLabel;

    SubmittedDocument(
            ApplicationStatusHistory statusHistory, DocType docType, StoredFile storedFile, String versionLabel) {
        this.statusHistory = statusHistory;
        this.docType = docType;
        this.storedFile = storedFile;
        this.versionLabel = versionLabel;
    }
}
