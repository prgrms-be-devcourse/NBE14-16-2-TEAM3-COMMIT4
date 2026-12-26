package com.back.domain.posting.repository;

import com.back.domain.posting.entity.JobPosting;
import com.back.domain.posting.entity.PostingRequirement;
import java.util.Collection;
import java.util.List;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;

public interface PostingRequirementRepository extends JpaRepository<PostingRequirement, Long> {

    @Query("select r from PostingRequirement r left join fetch r.talentTag"
            + " where r.posting = :posting order by r.sortOrder, r.id")
    List<PostingRequirement> findAllOfPosting(JobPosting posting);

    List<PostingRequirement> findByPostingIdOrderBySortOrderAscIdAsc(Long postingId);

    List<PostingRequirement> findByPostingIdInOrderByPostingIdAscSortOrderAscIdAsc(Collection<Long> postingIds);

    /** AI 가 정리한 줄의 학력 기준을 비운다. 수집할 때 코드로 넣은 줄(sort_order -1)은 둔다. */
    @Modifying(flushAutomatically = true)
    @Query("update PostingRequirement r set r.minEducation = null where r.posting.id = :postingId and r.sortOrder >= 0")
    void clearOrganizedEducation(Long postingId);
}
