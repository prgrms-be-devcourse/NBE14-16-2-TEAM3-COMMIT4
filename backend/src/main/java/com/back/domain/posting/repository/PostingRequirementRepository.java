package com.back.domain.posting.repository;

import com.back.domain.posting.entity.JobPosting;
import com.back.domain.posting.entity.PostingRequirement;
import java.util.Collection;
import java.util.List;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

public interface PostingRequirementRepository extends JpaRepository<PostingRequirement, Long> {

    @Query("select r from PostingRequirement r left join fetch r.talentTag"
            + " where r.posting = :posting order by r.sortOrder, r.id")
    List<PostingRequirement> findAllOfPosting(JobPosting posting);

    List<PostingRequirement> findByPostingIdOrderBySortOrderAscIdAsc(Long postingId);

    List<PostingRequirement> findByPostingIdInOrderByPostingIdAscSortOrderAscIdAsc(Collection<Long> postingIds);
}
