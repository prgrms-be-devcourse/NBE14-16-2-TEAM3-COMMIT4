package com.back.domain.reference.repository;

import com.back.domain.reference.entity.Skill;
import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface SkillRepository extends JpaRepository<Skill, Long> {

    /**
     * 이름이나 다른 이름에 검색어가 들어간 스킬을 이름 순으로 준다. 대소문자는 DB 의 정렬 규칙(utf8mb4_0900_ai_ci)이 가리지 않는다.
     * LOCATE 는 % 와 _ 를 글자 그대로 찾고, 빈 검색어는 모든 이름에 맞는다.
     */
    @Query(value = """
                    SELECT * FROM skills s
                    WHERE LOCATE(:keyword, s.name) > 0
                       OR EXISTS (SELECT 1 FROM skill_aliases a
                                  WHERE a.skill_id = s.id AND LOCATE(:keyword, a.alias) > 0)
                    ORDER BY s.name
                    """, nativeQuery = true)
    List<Skill> search(@Param("keyword") String keyword);

    /** 이름이나 다른 이름이 똑같은 스킬 하나. 이름이 맞는 것이 먼저다. */
    @Query(value = """
                    SELECT * FROM skills s
                    WHERE s.name = :name
                       OR s.id IN (SELECT a.skill_id FROM skill_aliases a WHERE a.alias = :name)
                    ORDER BY s.name = :name DESC, s.id
                    LIMIT 1
                    """, nativeQuery = true)
    Optional<Skill> findByNameOrAlias(@Param("name") String name);
}
