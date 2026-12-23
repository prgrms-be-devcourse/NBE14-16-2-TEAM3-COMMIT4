package com.back.domain.posting.repository;

import com.back.domain.posting.entity.JobPosting;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

public interface JobPostingRepository extends JpaRepository<JobPosting, Long> {

    /** 이 사용자에게 보이는 공고(수집한 공고이거나 내가 가져온 공고). 응답에 쓰는 회사도 함께 읽는다. */
    @Query("select p from JobPosting p join fetch p.company"
            + " where p.id = :postingId and (p.ownerUserId is null or p.ownerUserId = :userId)")
    Optional<JobPosting> findVisible(Long postingId, Long userId);
}
