package com.back.domain.posting.repository;

import com.back.domain.posting.entity.JobPosting;
import com.back.domain.posting.entity.RequirementStatus;
import com.back.domain.posting.entity.SourceType;
import jakarta.persistence.LockModeType;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.transaction.annotation.Transactional;

public interface JobPostingRepository extends JpaRepository<JobPosting, Long> {

    @Query("""
            select p from JobPosting p join fetch p.company
            where p.id = :postingId and (p.ownerUserId is null or p.ownerUserId = :userId)
            """)
    Optional<JobPosting> findVisibleWithCompany(Long postingId, Long userId);

    /** 수집한 공고(주인 없음) 가운데 같은 주소의 것. */
    Optional<JobPosting> findByOwnerUserIdIsNullAndSourceUrl(String sourceUrl);

    /** 주인과 주소로 찾는다. 수집 공고의 주인은 0 이다. 유일 키 색인을 쓰려고 그 식 그대로 적는다. */
    @Query(
            value = "select * from job_postings where ifnull(owner_user_id, 0) = :owner and source_url in (:urls)",
            nativeQuery = true)
    List<JobPosting> findByOwnerKeyAndSourceUrls(long owner, Collection<String> urls);

    /** 요건을 정리할 공고. 열려 있는 것 가운데 대기 중이거나 실패한 것. 몇 번까지 다시 해 볼지는 정리기가 본다. */
    @Query("select p.id as id, p.ownerUserId as ownerUserId, p.sourceUrl as sourceUrl from JobPosting p"
            + " where p.status = com.back.domain.posting.entity.PostingStatus.OPEN"
            + " and p.requirementStatus <> com.back.domain.posting.entity.RequirementStatus.DONE"
            + " order by p.id")
    List<RequirementTarget> findRequirementTargets();

    interface RequirementTarget {
        Long getId();

        Long getOwnerUserId();

        String getSourceUrl();
    }

    /** 같은 주소를 가져와 이미 요건을 정리한 공고들. 주소의 대소문자를 구분하지 않으므로 부르는 쪽에서 다시 고른다. */
    List<JobPosting> findBySourceTypeAndSourceUrlAndRequirementStatusOrderById(
            SourceType sourceType, String sourceUrl, RequirementStatus requirementStatus);

    /** 요건을 다시 정리하기 전에 지운다. 수집할 때 코드로 넣은 학력 줄은 남긴다. */
    @Modifying(flushAutomatically = true)
    @Query(
            value = "delete from posting_requirements where posting_id = :postingId and sort_order >= 0",
            nativeQuery = true)
    void deleteOrganizedRequirements(Long postingId);

    /** 추천 점수를 비우고 추천에서 뺀다. 줄은 남겨야 알림을 보낸 시각(notified_at)이 지켜진다. */
    @Modifying(flushAutomatically = true)
    @Query(
            value = "update recommendation_scores set required_score = null, preferred_score = null,"
                    + " talent_score = null, total_score = null, is_recommended = false where posting_id = :postingId",
            nativeQuery = true)
    void clearRecommendations(Long postingId);

    /** 주소가 그 앞부분으로 시작하고 원문이 내려갔다는 표시가 없는 수집 공고. */
    List<JobPosting> findByOwnerUserIdIsNullAndSourceRemovedAtIsNullAndSourceUrlStartingWith(String prefix);

    /** 이미 닫힌 공고에 원문이 내려간 시각을 적는다. */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("update JobPosting p set p.sourceRemovedAt = :removedAt"
            + " where p.id in :ids and p.status = com.back.domain.posting.entity.PostingStatus.CLOSED")
    void markRemoved(List<Long> ids, LocalDateTime removedAt);

    /** 원문이 내려간 공고를 닫는다. 다른 칸은 건드리지 않는다. */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("update JobPosting p set p.status = com.back.domain.posting.entity.PostingStatus.CLOSED,"
            + " p.sourceRemovedAt = :removedAt"
            + " where p.id in :ids and p.status = com.back.domain.posting.entity.PostingStatus.OPEN")
    int closeRemoved(List<Long> ids, LocalDateTime removedAt);

    /** 마감일이 지난 열린 공고를 닫는다. 가져온 공고도 함께 닫는다. */
    @Transactional
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("update JobPosting p set p.status = com.back.domain.posting.entity.PostingStatus.CLOSED"
            + " where p.status = com.back.domain.posting.entity.PostingStatus.OPEN and p.deadline < :today")
    int closeExpired(LocalDate today);

    /** 추천 점수를 새로 낼 수 있는 공고: 열려 있고 요건 정리를 마친, 그 회원이 볼 수 있는 공고. */
    @Query("select p.id from JobPosting p where p.status = com.back.domain.posting.entity.PostingStatus.OPEN"
            + " and p.requirementStatus = com.back.domain.posting.entity.RequirementStatus.DONE"
            + " and (p.ownerUserId is null or p.ownerUserId = :userId)")
    List<Long> findRecommendableIds(long userId);

    /** 그 회원이 볼 수 있는 공고. 점수를 쓰는 동안 요건이 바뀌지 않게 공유 잠금을 건다. */
    @Lock(LockModeType.PESSIMISTIC_READ)
    @Query("select p from JobPosting p where p.id in :ids and (p.ownerUserId is null or p.ownerUserId = :userId)"
            + " order by p.id")
    List<JobPosting> findVisibleForShare(Collection<Long> ids, long userId);
}
