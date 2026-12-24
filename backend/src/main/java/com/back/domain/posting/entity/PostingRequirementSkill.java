package com.back.domain.posting.entity;

import com.back.domain.reference.entity.Skill;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.Id;
import jakarta.persistence.IdClass;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;

/** 요건 한 줄이 뜻하는 기술 하나. 추천 점수는 이것과 사용자의 기술을 비교한다. */
@Getter
@Entity
@Table(name = "posting_requirement_skills")
@IdClass(PostingRequirementSkillId.class)
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class PostingRequirementSkill {

    @Id
    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "requirement_id", nullable = false)
    private PostingRequirement requirement;

    @Id
    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "skill_id", nullable = false)
    private Skill skill;

    /** 요구 점수. null 이면 점수를 따지지 않는다. */
    @Column(name = "min_score")
    private Integer minScore;

    public PostingRequirementSkill(PostingRequirement requirement, Skill skill) {
        this(requirement, skill, null);
    }

    public PostingRequirementSkill(PostingRequirement requirement, Skill skill, Integer minScore) {
        this.requirement = requirement;
        this.skill = skill;
        this.minScore = minScore;
    }
}
