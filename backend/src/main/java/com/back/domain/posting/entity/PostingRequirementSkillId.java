package com.back.domain.posting.entity;

/** posting_requirement_skills 의 기본 키: 요건 id 와 기술 id. 이름은 엔티티의 칸 이름과 같아야 해서 Id 를 붙이지 않는다. */
public record PostingRequirementSkillId(Long requirement, Long skill) {}
