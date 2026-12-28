package com.back.domain.career.entity;

import com.back.domain.reference.entity.CompanySize;
import com.back.domain.reference.entity.Education;
import com.back.domain.reference.entity.JobCategory;
import com.back.domain.reference.entity.Region;
import jakarta.persistence.CollectionTable;
import jakarta.persistence.Column;
import jakarta.persistence.ElementCollection;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.JoinTable;
import jakarta.persistence.ManyToMany;
import jakarta.persistence.Table;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

/**
 * 회원 한 명의 커리어 프로필. 회원마다 한 줄뿐이라 회원 id 가 기본 키다.
 *
 * <p>이 테이블에는 created_at 이 없어서 BaseEntity 를 쓰지 않는다.
 */
@Getter
@Entity
@Table(name = "career_profiles")
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class CareerProfile {

    // users 는 다른 담당의 테이블이라 엔티티 대신 id 값만 들고 있는다.
    @Id
    @Column(name = "user_id", nullable = false)
    private Long userId;

    /** 경력 연수. 0 이면 신입, 아직 안 적었으면 null. */
    @Column(name = "career_years")
    private Integer careerYears;

    @Enumerated(EnumType.STRING)
    @JdbcTypeCode(SqlTypes.VARCHAR)
    @Column(name = "education", length = 10)
    private Education education;

    @Column(name = "updated_at", nullable = false)
    private LocalDateTime updatedAt;

    /** 직무, 연차, 스킬을 처음 모두 채운 시각. 아침 추천 알림이 그 뒤에 올라온 공고만 알리는 데 쓴다. */
    @Column(name = "filled_at")
    private LocalDateTime filledAt;

    @ElementCollection
    @CollectionTable(name = "career_profile_job_categories", joinColumns = @JoinColumn(name = "user_id"))
    @Enumerated(EnumType.STRING)
    @JdbcTypeCode(SqlTypes.VARCHAR)
    @Column(name = "job_category", nullable = false, length = 20)
    private Set<JobCategory> jobCategories = new HashSet<>();

    /** 선호하는 회사 크기. 비어 있으면 전체로 본다. */
    @ElementCollection
    @CollectionTable(name = "career_profile_company_sizes", joinColumns = @JoinColumn(name = "user_id"))
    @Enumerated(EnumType.STRING)
    @JdbcTypeCode(SqlTypes.VARCHAR)
    @Column(name = "company_size", nullable = false, length = 10)
    private Set<CompanySize> companySizes = new HashSet<>();

    /** 선호 지역. 비어 있으면 전체로 본다. */
    @ManyToMany
    @JoinTable(
            name = "career_profile_regions",
            joinColumns = @JoinColumn(name = "user_id"),
            inverseJoinColumns = @JoinColumn(name = "region_id"))
    private Set<Region> regions = new HashSet<>();

    // Set 이 아니라 List 로 둔다. 순서 칸이 없는 List 는 바뀌면 하이버네이트가 이 회원의 줄을 모두 지우고 새로 넣는다.
    // 그래서 같은 스킬의 점수만 바꿔도 기본 키가 겹치지 않는다.
    @ElementCollection
    @CollectionTable(name = "career_profile_skills", joinColumns = @JoinColumn(name = "user_id"))
    private List<CareerProfileSkill> skills = new ArrayList<>();

    public CareerProfile(Long userId) {
        this.userId = userId;
    }

    /**
     * 프로필 전체를 새 값으로 바꾼다. 빠진 항목은 지워진다.
     *
     * @param updatedAt 고친 시각. 스킬이나 지역만 바뀌면 career_profiles 줄은 그대로라 DB 가 시각을 바꿔 주지 않아서 직접 받는다.
     */
    public void replace(
            Integer careerYears,
            Education education,
            Collection<JobCategory> jobCategories,
            Collection<CompanySize> companySizes,
            Collection<Region> regions,
            Collection<CareerProfileSkill> skills,
            LocalDateTime updatedAt) {
        this.careerYears = careerYears;
        this.education = education;
        this.updatedAt = updatedAt;
        replaceAll(this.jobCategories, jobCategories);
        replaceAll(this.companySizes, companySizes);
        replaceAll(this.regions, regions);
        replaceAll(this.skills, skills);
        if (filledAt == null && careerYears != null && !this.jobCategories.isEmpty() && !this.skills.isEmpty()) {
            filledAt = updatedAt;
        }
    }

    private static <T> void replaceAll(Collection<T> current, Collection<T> next) {
        current.clear();
        current.addAll(next);
    }
}
