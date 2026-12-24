package com.back.domain.document.entity;

import com.back.domain.reference.entity.Education;
import jakarta.persistence.CascadeType;
import jakarta.persistence.CollectionTable;
import jakarta.persistence.Column;
import jakarta.persistence.ElementCollection;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.FetchType;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.OneToMany;
import jakarta.persistence.OneToOne;
import jakarta.persistence.OrderBy;
import jakarta.persistence.Table;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

/**
 * 문서 버전 하나의 검토 결과. 문서의 내용을 사이트가 비교할 수 있는 항목으로 옮긴 것이고, 버전마다 하나뿐이다.
 *
 * <p>끝난 결과만 저장한다. 버전을 지우면 DB 가 함께 지운다.
 */
@Getter
@Entity
@Table(name = "normalized_documents")
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class NormalizedDocument {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @OneToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "document_version_id", nullable = false, unique = true)
    private DocumentVersion documentVersion;

    @Enumerated(EnumType.STRING)
    @JdbcTypeCode(SqlTypes.VARCHAR)
    @Column(name = "method", nullable = false, length = 10)
    private ReviewMethod method;

    /** 문서에서 읽은 경력 연수. 0 이면 신입, 읽지 못했으면 null. */
    @Column(name = "career_years")
    private Integer careerYears;

    /** 문서에서 읽은 최종 학력. 읽지 못했으면 null. */
    @Enumerated(EnumType.STRING)
    @JdbcTypeCode(SqlTypes.VARCHAR)
    @Column(name = "education", length = 10)
    private Education education;

    /** 검토를 마친 시각. 나중에 고쳐도 그대로다. */
    @Column(name = "created_at", nullable = false, updatable = false)
    private LocalDateTime createdAt;

    // 아래 네 목록은 순서 칸이 없는 List 라서, 바뀌면 하이버네이트가 이 결과의 줄을 모두 지우고 새로 넣는다.
    // 그래서 같은 스킬의 점수만 바꿔도 기본 키가 겹치지 않는다.
    @ElementCollection
    @CollectionTable(
            name = "normalized_document_job_categories",
            joinColumns = @JoinColumn(name = "normalized_document_id"))
    private List<NormalizedDocumentJobCategory> jobCategories = new ArrayList<>();

    @ElementCollection
    @CollectionTable(name = "normalized_document_regions", joinColumns = @JoinColumn(name = "normalized_document_id"))
    private List<NormalizedDocumentRegion> regions = new ArrayList<>();

    @ElementCollection
    @CollectionTable(name = "normalized_document_skills", joinColumns = @JoinColumn(name = "normalized_document_id"))
    private List<NormalizedDocumentSkill> skills = new ArrayList<>();

    @ElementCollection
    @CollectionTable(
            name = "normalized_document_talent_tags",
            joinColumns = @JoinColumn(name = "normalized_document_id"))
    private List<NormalizedDocumentTalentTag> talentTags = new ArrayList<>();

    @OneToMany(mappedBy = "normalizedDocument", cascade = CascadeType.ALL, orphanRemoval = true)
    @OrderBy("id")
    private List<NormalizedDocumentExperience> experiences = new ArrayList<>();

    public NormalizedDocument(DocumentVersion documentVersion, ReviewMethod method, LocalDateTime createdAt) {
        this.documentVersion = documentVersion;
        this.method = method;
        this.createdAt = createdAt;
    }

    /** 경험을 뺀 항목을 모두 새 값으로 바꾼다. 빠진 항목은 지워진다. */
    public void replace(
            Integer careerYears,
            Education education,
            Collection<NormalizedDocumentJobCategory> jobCategories,
            Collection<NormalizedDocumentRegion> regions,
            Collection<NormalizedDocumentSkill> skills,
            Collection<NormalizedDocumentTalentTag> talentTags) {
        this.careerYears = careerYears;
        this.education = education;
        replaceAll(this.jobCategories, jobCategories);
        replaceAll(this.regions, regions);
        replaceAll(this.skills, skills);
        replaceAll(this.talentTags, talentTags);
    }

    public void addExperience(String content, ItemOrigin origin) {
        experiences.add(new NormalizedDocumentExperience(this, content, origin));
    }

    /**
     * 사용자가 확인한 내용으로 경험을 고친다. 빠진 경험은 지워진다.
     *
     * @param contentsById 남길 경험의 id 와 내용. 모두 이 결과의 경험이어야 한다
     */
    public void editExperiences(Map<Long, String> contentsById) {
        experiences.removeIf(experience -> !contentsById.containsKey(experience.getId()));
        experiences.forEach(experience -> experience.edit(contentsById.get(experience.getId())));
    }

    private static <T> void replaceAll(Collection<T> current, Collection<T> next) {
        current.clear();
        current.addAll(next);
    }
}
