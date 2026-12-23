package com.back.domain.posting.entity;

import com.back.domain.reference.entity.JobCategory;
import com.back.domain.reference.entity.Region;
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
import java.time.LocalDate;
import java.time.LocalDateTime;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;
import org.springframework.data.annotation.CreatedDate;
import org.springframework.data.annotation.LastModifiedDate;
import org.springframework.data.jpa.domain.support.AuditingEntityListener;

/**
 * 채용 공고 하나.
 *
 * <p>수집한 공고(crawled)는 주인이 없고 모두에게 보인다. 사용자가 가져온 공고(importedBy)는 가져온 사람에게만 보인다.
 *
 * <p>같은 주소를 두 번 넣지 못하게 하는 유일 키(uk_job_postings_owner_url)는 함수형이라 여기 적지 못한다. Flyway 가 만든다.
 */
@Getter
@Entity
@Table(name = "job_postings")
@EntityListeners(AuditingEntityListener.class)
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class JobPosting {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "company_id", nullable = false)
    private Company company;

    /** 가져온 사용자. 수집한 공고는 null. users 는 다른 담당의 테이블이라 id 값만 들고 있는다. */
    @Column(name = "owner_user_id")
    private Long ownerUserId;

    @Enumerated(EnumType.STRING)
    @JdbcTypeCode(SqlTypes.VARCHAR)
    @Column(name = "source_type", nullable = false, length = 10)
    private SourceType sourceType;

    @Column(name = "title", nullable = false, length = 200)
    private String title;

    @Enumerated(EnumType.STRING)
    @JdbcTypeCode(SqlTypes.VARCHAR)
    @Column(name = "job_category", length = 20)
    private JobCategory jobCategory;

    @Column(name = "experience", length = 50)
    private String experience;

    @Column(name = "min_career_years")
    private Integer minCareerYears;

    @Column(name = "max_career_years")
    private Integer maxCareerYears;

    @Column(name = "deadline")
    private LocalDate deadline;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "region_id")
    private Region region;

    @Column(name = "source_url", nullable = false, length = 700)
    private String sourceUrl;

    @JdbcTypeCode(SqlTypes.LONGVARCHAR)
    @Column(name = "description", columnDefinition = "MEDIUMTEXT")
    private String description;

    @JdbcTypeCode(SqlTypes.CHAR)
    @Column(name = "content_hash", length = 64)
    private String contentHash;

    @Enumerated(EnumType.STRING)
    @JdbcTypeCode(SqlTypes.VARCHAR)
    @Column(name = "status", nullable = false, length = 10)
    private PostingStatus status;

    /** 원문이 내려간 시각. */
    @Column(name = "source_removed_at")
    private LocalDateTime sourceRemovedAt;

    @Enumerated(EnumType.STRING)
    @JdbcTypeCode(SqlTypes.VARCHAR)
    @Column(name = "requirement_status", nullable = false, length = 10)
    private RequirementStatus requirementStatus;

    @CreatedDate
    @Column(name = "first_collected_at", nullable = false, updatable = false)
    private LocalDateTime firstCollectedAt;

    @LastModifiedDate
    @Column(name = "updated_at", nullable = false)
    private LocalDateTime updatedAt;

    private JobPosting(
            SourceType sourceType, Long ownerUserId, Company company, String sourceUrl, PostingContent content) {
        this.sourceType = sourceType;
        this.ownerUserId = ownerUserId;
        this.company = company;
        this.sourceUrl = sourceUrl;
        this.title = content.title();
        this.jobCategory = content.jobCategory();
        this.experience = content.experience();
        this.minCareerYears = content.minCareerYears();
        this.maxCareerYears = content.maxCareerYears();
        this.deadline = content.deadline();
        this.region = content.region();
        this.description = content.description();
        this.contentHash = content.contentHash();
        this.status = PostingStatus.OPEN;
        this.requirementStatus = RequirementStatus.PENDING;
    }

    /** 채용 사이트에서 수집한 공고. */
    public static JobPosting crawled(Company company, String sourceUrl, PostingContent content) {
        return new JobPosting(SourceType.CRAWLED, null, company, sourceUrl, content);
    }

    /** 사용자가 주소로 가져온 공고. 주인이 꼭 있어야 한다. */
    public static JobPosting importedBy(Long ownerUserId, Company company, String sourceUrl, PostingContent content) {
        if (ownerUserId == null) {
            throw new IllegalArgumentException("가져온 공고는 가져온 사용자가 있어야 합니다.");
        }
        return new JobPosting(SourceType.USER, ownerUserId, company, sourceUrl, content);
    }

    /**
     * 다시 수집한 사실 값으로 고친다. 직무, 본문, 요건 정리 상태는 그대로 둔다.
     *
     * <p>사용자가 가져온 공고는 수집으로 고치지 않는다.
     */
    public void recollect(PostingContent content) {
        if (sourceType != SourceType.CRAWLED) {
            throw new IllegalStateException("수집한 공고만 다시 수집할 수 있습니다.");
        }
        this.title = content.title();
        this.experience = content.experience();
        this.minCareerYears = content.minCareerYears();
        this.maxCareerYears = content.maxCareerYears();
        this.deadline = content.deadline();
        this.region = content.region();
        this.contentHash = content.contentHash();
    }
}
