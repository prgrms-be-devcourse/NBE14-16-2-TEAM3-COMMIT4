package com.back.domain.posting.repository;

import com.back.domain.posting.entity.JobPostingSkill;
import com.back.domain.posting.entity.JobPostingSkillId;
import org.springframework.data.jpa.repository.JpaRepository;

public interface JobPostingSkillRepository extends JpaRepository<JobPostingSkill, JobPostingSkillId> {}
