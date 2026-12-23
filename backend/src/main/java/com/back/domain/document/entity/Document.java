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

/** 내 문서 하나. 이름과 종류를 갖고, 실제 파일은 버전(DocumentVersion)마다 달린다. */
@Getter
@Entity
@Table(name = "documents")
@EntityListeners(AuditingEntityListener.class)
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class Document {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    // users 는 다른 담당의 테이블이라 엔티티 대신 id 값만 들고 있는다.
    @Column(name = "user_id", nullable = false)
    private Long userId;

    @Enumerated(EnumType.STRING)
    @JdbcTypeCode(SqlTypes.VARCHAR)
    @Column(name = "doc_type", nullable = false, length = 15)
    private DocType docType;

    @Column(name = "name", nullable = false, length = 100)
    private String name;

    /** 지금까지 내준 가장 큰 버전 번호. 버전을 지워도 줄이지 않는다. */
    @Column(name = "last_version_no", nullable = false)
    private int lastVersionNo;

    @CreatedDate
    @Column(name = "created_at", nullable = false, updatable = false)
    private LocalDateTime createdAt;

    public Document(Long userId, DocType docType, String name) {
        this.userId = userId;
        this.docType = docType;
        this.name = name;
    }

    /** 새 버전이 쓸 번호를 내준다. 지운 번호는 다시 쓰지 않는다. */
    public int nextVersionNo() {
        return ++lastVersionNo;
    }
}
