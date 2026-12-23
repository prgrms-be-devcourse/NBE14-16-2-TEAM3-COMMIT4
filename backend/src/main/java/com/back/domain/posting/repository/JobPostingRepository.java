package com.back.domain.posting.repository;

import com.back.domain.posting.entity.JobPosting;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

public interface JobPostingRepository extends JpaRepository<JobPosting, Long> {

    @Query("""
            select p from JobPosting p join fetch p.company
            where p.id = :postingId and (p.ownerUserId is null or p.ownerUserId = :userId)
            """)
    Optional<JobPosting> findVisibleWithCompany(Long postingId, Long userId);

    /** 수집한 공고(주인 없음) 가운데 같은 주소의 것. */
    Optional<JobPosting> findByOwnerUserIdIsNullAndSourceUrl(String sourceUrl);
}
