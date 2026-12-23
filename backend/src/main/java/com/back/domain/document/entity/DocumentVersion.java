package com.back.domain.document.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EntityListeners;
import jakarta.persistence.FetchType;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;
import java.time.LocalDateTime;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.springframework.data.annotation.CreatedDate;
import org.springframework.data.jpa.domain.support.AuditingEntityListener;

/**
 * 문서의 버전 하나. 어떤 파일(StoredFile)인지 가리킨다.
 *
 * <p>파일은 다른 테이블도 함께 가리킬 수 있어서 버전을 지울 때 파일을 따라 지우지 않는다(cascade, orphanRemoval 없음).
 */
@Getter
@Entity
@Table(
        name = "document_versions",
        uniqueConstraints =
                @UniqueConstraint(
                        name = "uk_document_versions_no",
                        columnNames = {"document_id", "version_no"}))
@EntityListeners(AuditingEntityListener.class)
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class DocumentVersion {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "document_id", nullable = false)
    private Document document;

    @Column(name = "version_no", nullable = false)
    private int versionNo;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "stored_file_id", nullable = false)
    private StoredFile storedFile;

    @Column(name = "memo", length = 500)
    private String memo;

    @CreatedDate
    @Column(name = "created_at", nullable = false, updatable = false)
    private LocalDateTime createdAt;

    public DocumentVersion(Document document, int versionNo, StoredFile storedFile, String memo) {
        this.document = document;
        this.versionNo = versionNo;
        this.storedFile = storedFile;
        this.memo = memo;
    }
}
