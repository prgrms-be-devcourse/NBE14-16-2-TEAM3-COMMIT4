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

/** 인재상 꼬리표 목록. 예: 협업, 성장 */
@Getter
@Entity
@Table(name = "talent_tags")
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class TalentTag {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "name", nullable = false, length = 50, unique = true)
    private String name;

    public TalentTag(String name) {
        this.name = name;
    }
}
