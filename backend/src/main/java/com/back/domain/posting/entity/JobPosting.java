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
import java.util.Objects;
import java.util.regex.Pattern;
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

    /** 아침 추천 알림에서 처리한 시각. 알림이 SQL 로만 적으므로 공고를 저장할 때 덮어쓰지 않게 읽기만 한다. */
    @Column(name = "recommend_notified_at", insertable = false, updatable = false)
    private LocalDateTime recommendNotifiedAt;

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
     * 다시 수집한 사실 값으로 고치고, 요건을 다시 정리하게 PENDING 으로 되돌린다. 본문은 수집이 채우지 않으므로 그대로 두고, 직무는 수집처가 알려 줄 때만 고친다(AI 가 채운 값을 지우지 않는다).
     * 연차 구간은 수집이 읽었거나 경력 원문이 바뀌었을 때만 고친다.
     *
     * <p>사용자가 가져온 공고는 수집으로 고치지 않는다.
     */
    public void recollect(PostingContent content) {
        if (sourceType != SourceType.CRAWLED) {
            throw new IllegalStateException("수집한 공고만 다시 수집할 수 있습니다.");
        }
        if (content.minCareerYears() != null || !Objects.equals(experience, content.experience())) {
            this.minCareerYears = content.minCareerYears();
            this.maxCareerYears = content.maxCareerYears();
        }
        this.title = content.title();
        if (content.jobCategory() != null) {
            this.jobCategory = content.jobCategory();
        }
        this.experience = content.experience();
        this.deadline = content.deadline();
        this.region = content.region();
        this.contentHash = content.contentHash();
        this.requirementStatus = RequirementStatus.PENDING;
    }

    /**
     * 수집처가 알려 준 직무만 고친다. 요건은 다시 정리하지 않는다. 알려 주지 않으면 그대로 둔다.
     *
     * @return 고쳤는지
     */
    public boolean recategorize(JobCategory category) {
        if (category == null || category == jobCategory) {
            return false;
        }
        this.jobCategory = category;
        return true;
    }

    /**
     * 수집에서 다시 보인 공고. 원문이 내려갔다는 표시를 지우고, 마감일이 지나지 않았으면 다시 연다.
     *
     * @return 다시 열었는지
     */
    public boolean seenAgain(LocalDate today) {
        this.sourceRemovedAt = null;
        if (status == PostingStatus.OPEN || (deadline != null && deadline.isBefore(today))) {
            return false;
        }
        this.status = PostingStatus.OPEN;
        return true;
    }

    /** 접수 중인지. 목록 조회의 조건(PostingQueryRepository.stillOpen)과 같아야 한다. */
    public boolean isOpen(LocalDate today) {
        return status == PostingStatus.OPEN && (deadline == null || !deadline.isBefore(today));
    }

    /** 추천으로 보일 수 있는지. 목록 조회의 조건(PostingQueryRepository.recommendable)과 같아야 한다. */
    public boolean isRecommendable(LocalDate today) {
        return isOpen(today) && sourceRemovedAt == null && !isTakenDown();
    }

    /** 마감된 공고의 마감된 날. 목록 조회의 정렬(PostingQueryRepository.closedOn)과 같아야 한다. */
    public LocalDate closedOn(LocalDate today) {
        LocalDate expiredOn = deadline != null && deadline.isBefore(today) ? deadline : null;
        LocalDate removedOn = sourceRemovedAt == null ? null : sourceRemovedAt.toLocalDate();
        if (expiredOn != null && (removedOn == null || !removedOn.isBefore(expiredOn))) {
            return expiredOn;
        }
        return removedOn;
    }

    /**
     * 요건 정리를 마쳤다. 연차 구간은 비어 있을 때만 정리한 값으로 채운다. 수집이 경력 원문에서 읽은 값이 우선이다. 상한만 있으면 하한을 0
     * 으로 하고, DB 가 받지 않는 값은 버린다. 직무도 비어 있을 때만 채운다.
     */
    public void requirementsOrganized(Integer minYears, Integer maxYears, JobCategory category) {
        this.requirementStatus = RequirementStatus.DONE;
        if (jobCategory == null) {
            this.jobCategory = category;
        }
        if (minCareerYears != null || (minYears == null && maxYears == null)) {
            return;
        }
        int min = minYears == null ? 0 : minYears;
        if (min < 0 || min > 60 || (maxYears != null && (maxYears < min || maxYears > 60))) {
            return;
        }
        this.minCareerYears = min;
        this.maxCareerYears = maxYears;
    }

    public void requirementsFailed() {
        this.requirementStatus = RequirementStatus.FAILED;
    }

    private static final int TITLE_LENGTH = 200;

    // 이름보다 긴 말로 바꾸면 제목 칸을 넘을 수 있다. 이모지 같은 두 칸짜리 글자는 중간에서 자르지 않는다.
    private static String cutToTitleLength(String value) {
        if (value.length() <= TITLE_LENGTH) {
            return value;
        }
        int end = Character.isHighSurrogate(value.charAt(TITLE_LENGTH - 1)) ? TITLE_LENGTH - 1 : TITLE_LENGTH;
        return value.substring(0, end);
    }

    // 내린 공고의 원문 링크 자리에 넣는 값. 칸을 늘리지 않고 마감 공고와 가려내며, 주소 유일 키 때문에 id 를 붙인다.
    private static final String TAKEN_DOWN_PREFIX = "removed:";

    /**
     * 회사 요청으로 내린다. 회사 이름, 제목, 마감일만 남기고 지역, 경력, 링크를 지운다. 이미 담거나 분석한 사람에게만 보여야 하며 목록,
     * 검색, 추천에서는 {@link #isTakenDown()} 인 공고를 뺀다.
     *
     * <p>사용자가 가져온 공고는 대상이 아니다.
     */
    public void takeDown() {
        if (sourceType != SourceType.CRAWLED) {
            throw new IllegalStateException("수집한 공고만 내릴 수 있습니다.");
        }
        this.jobCategory = null;
        this.experience = null;
        this.minCareerYears = null;
        this.maxCareerYears = null;
        this.region = null;
        this.description = null;
        this.contentHash = null;
        this.sourceUrl = TAKEN_DOWN_PREFIX + id;
        this.status = PostingStatus.CLOSED;
    }

    /** 회사 요청으로 내린 공고인지. 내린 공고는 원문 링크가 없으므로 {@code getSourceUrl()} 값을 화면에 주지 않는다. */
    public boolean isTakenDown() {
        return sourceUrl.startsWith(TAKEN_DOWN_PREFIX);
    }

    /** 회사가 이름까지 지워 달라고 했을 때 회사를 바꿔 끼우고, 제목에 든 이름도 가린다. */
    public void hideCompanyName(Company anonymous) {
        if (!isTakenDown()) {
            throw new IllegalStateException("내린 공고만 회사 이름을 가릴 수 있습니다.");
        }
        String name = company.getName().strip();
        String hidden = replaceName(title, name, anonymous.getName());
        String core = CompanyNames.withoutLegalForm(name);
        if (!core.isEmpty()) {
            hidden = replaceName(hidden, core, anonymous.getName());
        }
        this.title = cutToTitleLength(hidden);
        this.company = anonymous;
    }

    private static String replaceName(String text, String name, String replacement) {
        return Pattern.compile(Pattern.quote(name), Pattern.CASE_INSENSITIVE)
                .matcher(text)
                .replaceAll(replacement);
    }
}
