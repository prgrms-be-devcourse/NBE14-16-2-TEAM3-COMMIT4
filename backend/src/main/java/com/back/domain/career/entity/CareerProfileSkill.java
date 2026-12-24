package com.back.domain.career.entity;

import com.back.domain.reference.entity.Skill;
import jakarta.persistence.Column;
import jakarta.persistence.Embeddable;
import jakarta.persistence.FetchType;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import lombok.AccessLevel;
import lombok.EqualsAndHashCode;
import lombok.Getter;
import lombok.NoArgsConstructor;

/** 프로필에 넣은 스킬 하나와 내 점수. */
@Getter
@Embeddable
@EqualsAndHashCode
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class CareerProfileSkill {

    // 스킬 이름과 만점을 늘 함께 쓴다. EAGER 로 두면 목록을 읽을 때 한 번에 가져온다.
    @ManyToOne(fetch = FetchType.EAGER, optional = false)
    @JoinColumn(name = "skill_id", nullable = false)
    private Skill skill;

    /** 내 점수. 점수가 없는 스킬이거나 아직 안 적었으면 null. */
    @Column(name = "score")
    private Integer score;

    public CareerProfileSkill(Skill skill, Integer score) {
        this.skill = skill;
        this.score = score;
    }
}
