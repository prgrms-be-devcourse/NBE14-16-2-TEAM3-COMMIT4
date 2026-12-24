package com.back.domain.career.repository;

import com.back.domain.career.entity.CareerProfile;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

public interface CareerProfileRepository extends JpaRepository<CareerProfile, Long> {

    /** 관심 직무, 연차, 스킬이 모두 있는지 (명세 0-C 의 careerProfileFilled). */
    @Query("""
            select count(p) > 0 from CareerProfile p
            where p.userId = :userId
              and p.careerYears is not null
              and p.jobCategories is not empty
              and p.skills is not empty
            """)
    boolean isFilled(Long userId);
}
