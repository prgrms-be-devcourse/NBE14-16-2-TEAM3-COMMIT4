package com.back.domain.document.entity;

import com.back.domain.reference.entity.Skill;
import jakarta.persistence.Column;
import jakarta.persistence.Embeddable;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.FetchType;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

/** 검토 결과의 스킬 하나와 점수. */
@Getter
@Embeddable
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class NormalizedDocumentSkill {

    // 이름을 늘 함께 쓴다. EAGER 로 두면 목록을 읽을 때 한 번에 가져온다.
    @ManyToOne(fetch = FetchType.EAGER, optional = false)
    @JoinColumn(name = "skill_id", nullable = false)
    private Skill skill;

    /** 문서에 적힌 시험 점수. 점수가 없는 스킬이거나 읽지 못했으면 null. */
    @Column(name = "score")
    private Integer score;

    @Enumerated(EnumType.STRING)
    @JdbcTypeCode(SqlTypes.VARCHAR)
    @Column(name = "origin", nullable = false, length = 4)
    private ItemOrigin origin;

    public NormalizedDocumentSkill(Skill skill, Integer score, ItemOrigin origin) {
        this.skill = skill;
        this.score = score;
        this.origin = origin;
    }
}
