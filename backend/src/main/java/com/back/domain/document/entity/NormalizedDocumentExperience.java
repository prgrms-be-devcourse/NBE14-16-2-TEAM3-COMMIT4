package com.back.domain.document.entity;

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
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

/** 검토 결과의 경력, 경험 한 줄. 고칠 때 id 로 가리켜서 다른 항목과 달리 엔티티로 둔다. */
@Getter
@Entity
@Table(name = "normalized_document_experiences")
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class NormalizedDocumentExperience {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "normalized_document_id", nullable = false)
    private NormalizedDocument normalizedDocument;

    @JdbcTypeCode(SqlTypes.LONGVARCHAR)
    @Column(name = "content", nullable = false, columnDefinition = "TEXT")
    private String content;

    @Enumerated(EnumType.STRING)
    @JdbcTypeCode(SqlTypes.VARCHAR)
    @Column(name = "origin", nullable = false, length = 4)
    private ItemOrigin origin;

    NormalizedDocumentExperience(NormalizedDocument normalizedDocument, String content, ItemOrigin origin) {
        this.normalizedDocument = normalizedDocument;
        this.content = content;
        this.origin = origin;
    }

    /** 사용자가 내용을 고친다. 같은 내용이면 원래 origin 을 지킨다. */
    void edit(String newContent) {
        if (!content.equals(newContent)) {
            this.content = newContent;
            this.origin = ItemOrigin.USER;
        }
    }
}
