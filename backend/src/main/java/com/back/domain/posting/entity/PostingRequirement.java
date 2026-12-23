package com.back.domain.posting.entity;

import com.back.domain.reference.entity.Education;
import com.back.domain.reference.entity.TalentTag;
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

/**
 * 공고의 요건 한 줄.
 *
 * <p>기술(PostingRequirementSkill), 연차, 학력 중 어느 기준도 없는 요건은 추천 점수의 분모에서 뺀다.
 */
@Getter
@Entity
@Table(name = "posting_requirements")
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class PostingRequirement {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "posting_id", nullable = false)
    private JobPosting posting;

    @Enumerated(EnumType.STRING)
    @JdbcTypeCode(SqlTypes.VARCHAR)
    @Column(name = "kind", nullable = false, length = 10)
    private RequirementKind kind;

    @JdbcTypeCode(SqlTypes.LONGVARCHAR)
    @Column(name = "content", nullable = false, columnDefinition = "TEXT")
    private String content;

    /** 인재상 요건(TALENT)일 때만 있다. */
    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "talent_tag_id")
    private TalentTag talentTag;

    @Enumerated(EnumType.STRING)
    @JdbcTypeCode(SqlTypes.VARCHAR)
    @Column(name = "match_mode", length = 3)
    private MatchMode matchMode;

    @Column(name = "min_career_years")
    private Integer minCareerYears;

    @Enumerated(EnumType.STRING)
    @JdbcTypeCode(SqlTypes.VARCHAR)
    @Column(name = "min_education", length = 10)
    private Education minEducation;

    @Column(name = "sort_order", nullable = false)
    private int sortOrder;

    public PostingRequirement(
            JobPosting posting,
            RequirementKind kind,
            String content,
            TalentTag talentTag,
            MatchMode matchMode,
            Integer minCareerYears,
            Education minEducation,
            int sortOrder) {
        this.posting = posting;
        this.kind = kind;
        this.content = content;
        this.talentTag = talentTag;
        this.matchMode = matchMode;
        this.minCareerYears = minCareerYears;
        this.minEducation = minEducation;
        this.sortOrder = sortOrder;
    }

    /** 이 요건이 그 공고의 것인지. 저장된 공고끼리 id 로 비교한다. 다른 공고의 요건을 추천이나 분석 결과에 잇지 않으려고 쓴다. */
    public boolean belongsTo(JobPosting other) {
        return posting.getId() != null && posting.getId().equals(other.getId());
    }
}
