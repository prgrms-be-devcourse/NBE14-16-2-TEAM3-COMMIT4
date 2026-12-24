package com.back.domain.posting.repository;

import com.back.domain.posting.entity.PostingRequirement;
import com.back.domain.posting.entity.PostingRequirementSkill;
import com.back.domain.posting.entity.PostingRequirementSkillId;
import java.util.List;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

public interface PostingRequirementSkillRepository
        extends JpaRepository<PostingRequirementSkill, PostingRequirementSkillId> {

    /** 요건들의 기술. 요건 수와 상관없이 한 번에 읽는다. */
    @Query("select s from PostingRequirementSkill s join fetch s.skill"
            + " where s.requirement in :requirements order by s.skill.id")
    List<PostingRequirementSkill> findAllOfRequirements(List<PostingRequirement> requirements);

    List<PostingRequirementSkill> findByRequirementId(Long requirementId);
}
