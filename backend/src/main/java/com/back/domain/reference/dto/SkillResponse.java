package com.back.domain.reference.dto;

import com.back.domain.reference.entity.Skill;

/**
 * 화면에서 고를 스킬 하나.
 *
 * @param maxScore 점수를 받는 시험의 만점. null 이면 점수를 넣을 수 없는 스킬이다.
 */
public record SkillResponse(Long id, String name, Integer maxScore) {

    public static SkillResponse from(Skill skill) {
        return new SkillResponse(skill.getId(), skill.getName(), skill.getMaxScore());
    }
}
