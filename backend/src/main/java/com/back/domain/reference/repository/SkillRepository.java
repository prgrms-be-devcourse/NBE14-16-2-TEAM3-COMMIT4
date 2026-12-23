package com.back.domain.reference.repository;

import com.back.domain.reference.entity.Skill;
import java.util.List;
import org.springframework.data.jpa.repository.JpaRepository;

public interface SkillRepository extends JpaRepository<Skill, Long> {

    /** 대소문자는 DB 의 정렬 규칙(utf8mb4_0900_ai_ci)이 가리지 않는다. 검색어의 % 와 _ 는 글자 그대로 찾는다. */
    List<Skill> findByNameContainingOrderByName(String keyword);
}
