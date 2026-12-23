package com.back.domain.analysis.entity;

import com.back.domain.posting.entity.JobPosting;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EntityListeners;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.FetchType;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;
import java.math.BigDecimal;
import java.time.LocalDateTime;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;
import org.springframework.data.annotation.CreatedDate;
import org.springframework.data.jpa.domain.support.AuditingEntityListener;

/**
 * 맞춤 서류 분석 결과 하나.
 *
 * <p>끝난 분석(done)과 분석할 수 없었던 것(unavailable)만 저장한다. 진행 중이라는 사실은 Redis 에 둔다.
 */
@Getter
@Entity
@Table(name = "tailored_analyses")
@EntityListeners(AuditingEntityListener.class)
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class TailoredAnalysis {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    // users 는 다른 담당의 테이블이라 엔티티 대신 id 값만 들고 있는다.
    @Column(name = "user_id", nullable = false)
    private Long userId;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "posting_id", nullable = false)
    private JobPosting posting;

    /** 이 공고의 지원. 공고를 담기 전에 분석했으면 null 이다. 다른 담당의 테이블이라 id 값만 들고 있는다. */
    @Column(name = "application_id")
    private Long applicationId;

    /** 공고와 문서 버전 묶음의 해시. 같은 묶음이면 저장된 결과를 다시 쓴다. */
    @JdbcTypeCode(SqlTypes.CHAR)
    @Column(name = "bundle_key", nullable = false, length = 64)
    private String bundleKey;

    @Enumerated(EnumType.STRING)
    @JdbcTypeCode(SqlTypes.VARCHAR)
    @Column(name = "status", nullable = false, length = 15)
    private AnalysisStatus status;

    @Column(name = "unavailable_reason")
    private String unavailableReason;

    @Column(name = "required_match_rate", precision = 5, scale = 2)
    private BigDecimal requiredMatchRate;

    @Enumerated(EnumType.STRING)
    @JdbcTypeCode(SqlTypes.VARCHAR)
    @Column(name = "verdict", length = 15)
    private AnalysisVerdict verdict;

    @CreatedDate
    @Column(name = "created_at", nullable = false, updatable = false)
    private LocalDateTime createdAt;

    private TailoredAnalysis(
            Long userId, JobPosting posting, Long applicationId, String bundleKey, AnalysisStatus status) {
        this.userId = userId;
        this.posting = posting;
        this.applicationId = applicationId;
        this.bundleKey = bundleKey;
        this.status = status;
    }

    /** 끝난 분석. */
    public static TailoredAnalysis done(
            Long userId,
            JobPosting posting,
            Long applicationId,
            String bundleKey,
            BigDecimal requiredMatchRate,
            AnalysisVerdict verdict) {
        TailoredAnalysis analysis =
                new TailoredAnalysis(userId, posting, applicationId, bundleKey, AnalysisStatus.DONE);
        analysis.requiredMatchRate = requiredMatchRate;
        analysis.verdict = verdict;
        return analysis;
    }

    /** 분석할 수 없었던 것. 일치율과 판단은 비워 둔다. */
    public static TailoredAnalysis unavailable(
            Long userId, JobPosting posting, Long applicationId, String bundleKey, String reason) {
        TailoredAnalysis analysis =
                new TailoredAnalysis(userId, posting, applicationId, bundleKey, AnalysisStatus.UNAVAILABLE);
        analysis.unavailableReason = reason;
        return analysis;
    }
}
