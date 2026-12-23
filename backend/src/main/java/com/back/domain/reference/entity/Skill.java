package com.back.domain.reference.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;

/** 기술 이름 목록. 대소문자만 다른 이름은 DB 가 같은 이름으로 보고 막는다. */
@Getter
@Entity
@Table(name = "skills")
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class Skill {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "name", nullable = false, length = 100, unique = true)
    private String name;

    /** 급을 서로 비교할 수 있는 묶음. 급이 없는 스킬은 null 이다. */
    @Column(name = "grade_group", length = 50)
    private String gradeGroup;

    /** 묶음 안의 순서. 클수록 높은 급이고, gradeGroup 과 함께 있거나 함께 없다. */
    @Column(name = "grade_rank")
    private Integer gradeRank;

    /** 점수를 받는 시험의 만점. 점수가 없는 스킬은 null 이다. */
    @Column(name = "max_score")
    private Integer maxScore;

    public Skill(String name) {
        this.name = name;
    }
}
