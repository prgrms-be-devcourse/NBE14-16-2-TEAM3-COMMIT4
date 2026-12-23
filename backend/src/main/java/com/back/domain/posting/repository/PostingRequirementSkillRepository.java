package com.back.domain.posting.repository;

import com.back.domain.posting.entity.PostingRequirementSkill;
import com.back.domain.posting.entity.PostingRequirementSkillId;
import org.springframework.data.jpa.repository.JpaRepository;

public interface PostingRequirementSkillRepository
        extends JpaRepository<PostingRequirementSkill, PostingRequirementSkillId> {}
