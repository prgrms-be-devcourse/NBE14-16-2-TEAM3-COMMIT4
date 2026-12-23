package com.back.domain.reference.dto;

import com.back.domain.reference.entity.Region;
import com.back.domain.reference.entity.Skill;
import com.back.domain.reference.entity.TalentTag;

/** 화면에서 고를 보기 하나. 스킬, 지역, 인재상 꼬리표가 같은 모양을 쓴다. */
public record ReferenceResponse(Long id, String name) {

    public static ReferenceResponse from(Skill skill) {
        return new ReferenceResponse(skill.getId(), skill.getName());
    }

    public static ReferenceResponse from(Region region) {
        return new ReferenceResponse(region.getId(), region.getName());
    }

    public static ReferenceResponse from(TalentTag talentTag) {
        return new ReferenceResponse(talentTag.getId(), talentTag.getName());
    }
}
