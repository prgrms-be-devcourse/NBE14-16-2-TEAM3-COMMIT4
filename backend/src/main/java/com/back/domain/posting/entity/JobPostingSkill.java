package com.back.domain.posting.entity;

import com.back.domain.reference.entity.Skill;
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

/** 공고에 붙은 기술 하나. */
@Getter
@Entity
@Table(name = "job_posting_skills")
@IdClass(JobPostingSkillId.class)
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class JobPostingSkill {

    @Id
    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "posting_id", nullable = false)
    private JobPosting posting;

    @Id
    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "skill_id", nullable = false)
    private Skill skill;

    public JobPostingSkill(JobPosting posting, Skill skill) {
        this.posting = posting;
        this.skill = skill;
    }
}
