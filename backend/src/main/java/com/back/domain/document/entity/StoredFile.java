package com.back.domain.document.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EntityListeners;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.LocalDateTime;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;
import org.springframework.data.annotation.CreatedDate;
import org.springframework.data.jpa.domain.support.AuditingEntityListener;

/**
 * 올린 파일 하나와 거기서 뽑은 글자.
 *
 * <p>추출 상태와 뽑은 글자가 어긋나지 않도록 extracted(성공)와 extractFailed(실패)로만 만든다.
 *
 * <p>사용자별 용량(200MB)은 이 테이블의 sizeBytes 합으로 센다. 파일 하나는 30MB 까지이고 DB 의 CHECK 가 막는다.
 */
@Getter
@Entity
@Table(name = "stored_files")
@EntityListeners(AuditingEntityListener.class)
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class StoredFile {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    // users 는 다른 담당의 테이블이라 엔티티 대신 id 값만 들고 있는다.
    @Column(name = "user_id", nullable = false)
    private Long userId;

    @Column(name = "storage_key", nullable = false, length = 500, unique = true)
    private String storageKey;

    @Column(name = "original_name", nullable = false)
    private String originalName;

    @Column(name = "size_bytes", nullable = false)
    private long sizeBytes;

    @Column(name = "mime_type", nullable = false, length = 100)
    private String mimeType;

    @JdbcTypeCode(SqlTypes.LONGVARCHAR)
    @Column(name = "extracted_text", columnDefinition = "LONGTEXT")
    private String extractedText;

    @Enumerated(EnumType.STRING)
    @JdbcTypeCode(SqlTypes.VARCHAR)
    @Column(name = "extract_status", nullable = false, length = 10)
    private ExtractStatus extractStatus;

    @CreatedDate
    @Column(name = "uploaded_at", nullable = false, updatable = false)
    private LocalDateTime uploadedAt;

    private StoredFile(
            Long userId,
            String storageKey,
            String originalName,
            long sizeBytes,
            String mimeType,
            String extractedText,
            ExtractStatus extractStatus) {
        this.userId = userId;
        this.storageKey = storageKey;
        this.originalName = originalName;
        this.sizeBytes = sizeBytes;
        this.mimeType = mimeType;
        this.extractedText = extractedText;
        this.extractStatus = extractStatus;
    }

    /** 글자를 뽑는 데 성공한 파일. 뽑은 글자가 꼭 있어야 한다. */
    public static StoredFile extracted(
            Long userId,
            String storageKey,
            String originalName,
            long sizeBytes,
            String mimeType,
            String extractedText) {
        if (extractedText == null) {
            throw new IllegalArgumentException("추출에 성공한 파일은 뽑은 글자가 있어야 합니다.");
        }
        return new StoredFile(
                userId, storageKey, originalName, sizeBytes, mimeType, extractedText, ExtractStatus.SUCCESS);
    }

    /** 글자를 뽑지 못한 파일. 뽑은 글자는 비워 둔다. */
    public static StoredFile extractFailed(
            Long userId, String storageKey, String originalName, long sizeBytes, String mimeType) {
        return new StoredFile(userId, storageKey, originalName, sizeBytes, mimeType, null, ExtractStatus.FAILED);
    }
}
