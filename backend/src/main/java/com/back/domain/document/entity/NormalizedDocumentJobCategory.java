package com.back.domain.document.entity;

import com.back.domain.reference.entity.JobCategory;
import jakarta.persistence.Column;
import jakarta.persistence.Embeddable;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

/** 검토 결과의 관심 직무 하나. */
@Getter
@Embeddable
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class NormalizedDocumentJobCategory {

    @Enumerated(EnumType.STRING)
    @JdbcTypeCode(SqlTypes.VARCHAR)
    @Column(name = "job_category", nullable = false, length = 20)
    private JobCategory jobCategory;

    @Enumerated(EnumType.STRING)
    @JdbcTypeCode(SqlTypes.VARCHAR)
    @Column(name = "origin", nullable = false, length = 4)
    private ItemOrigin origin;

    public NormalizedDocumentJobCategory(JobCategory jobCategory, ItemOrigin origin) {
        this.jobCategory = jobCategory;
        this.origin = origin;
    }
}
