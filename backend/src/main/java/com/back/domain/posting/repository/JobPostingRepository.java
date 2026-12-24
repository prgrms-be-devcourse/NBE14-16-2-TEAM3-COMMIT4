package com.back.domain.posting.repository;

import com.back.domain.posting.entity.JobPosting;
import com.back.domain.posting.entity.PostingStatus;
import com.back.domain.posting.entity.RequirementStatus;
import com.back.domain.posting.entity.SourceType;
import jakarta.persistence.LockModeType;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;

public interface JobPostingRepository extends JpaRepository<JobPosting, Long> {

    // 회사 요청으로 내린 공고(JobPosting.takeDown)는 이미 담거나 분석한 사람에게만 보인다.
    @Query("""
            select p from JobPosting p join fetch p.company
            where p.id = :postingId and (p.ownerUserId is null or p.ownerUserId = :userId)
                and (p.sourceUrl not like 'removed:%'
                    or exists (select 1 from Application a where a.posting = p and a.userId = :userId)
                    or exists (select 1 from TailoredAnalysis t where t.posting = p and t.userId = :userId))
            """)
    Optional<JobPosting> findVisibleWithCompany(Long postingId, Long userId);

    /** 수집한 공고(주인 없음) 가운데 같은 주소의 것. */
    Optional<JobPosting> findByOwnerUserIdIsNullAndSourceUrl(String sourceUrl);

    /**
     * 요건을 정리할 공고. 열려 있고 내려가지 않은 것 가운데 대기 중이거나, 실패했지만 마지막 성공 뒤의 실패가 세 번 미만인 것. 서비스가
     * 바빠 실패한 것은 세지 않는다.
     */
    @Query("""
            select p.id from JobPosting p
            where p.status = com.back.domain.posting.entity.PostingStatus.OPEN and p.sourceUrl not like 'removed:%'
                and (p.requirementStatus = com.back.domain.posting.entity.RequirementStatus.PENDING
                    or (p.requirementStatus = com.back.domain.posting.entity.RequirementStatus.FAILED
                        and (select count(l) from AiCallLog l
                             where l.postingId = p.id
                                 and l.callType = com.back.domain.ai.entity.AiCallType.REQUIREMENT
                                 and l.result = com.back.domain.ai.entity.AiCallResult.FAILED
                                 and l.errorCode <> 'RATE_LIMITED'
                                 and l.id > (select coalesce(max(s.id), 0) from AiCallLog s
                                             where s.postingId = p.id
                                                 and s.result = com.back.domain.ai.entity.AiCallResult.SUCCESS
                                                 and s.callType = com.back.domain.ai.entity.AiCallType.REQUIREMENT)
                            ) < 3))
            order by p.id
            """)
    List<Long> findRequirementTargetIds();

    /** 같은 주소를 가져와 이미 요건을 정리한 공고 하나. */
    Optional<JobPosting> findFirstBySourceTypeAndSourceUrlAndRequirementStatusOrderById(
            SourceType sourceType, String sourceUrl, RequirementStatus requirementStatus);

    /** 그 회사들의 수집 공고. 검사와 삭제 사이에 누가 담지 못하게 잠그고 읽는다. */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select p from JobPosting p join fetch p.company c"
            + " where p.sourceType = com.back.domain.posting.entity.SourceType.CRAWLED and c.id in :companyIds")
    List<JobPosting> findCrawledByCompanyIdsForUpdate(List<Long> companyIds);

    /** 담았거나 맞춤 분석을 한 사람이 있는지. applications 는 다른 담당의 테이블이라 읽기만 한다. */
    @Query(
            value = "select exists(select 1 from applications where posting_id = :postingId)"
                    + " or exists(select 1 from tailored_analyses where posting_id = :postingId)",
            nativeQuery = true)
    long countKeptByUsers(Long postingId);

    /** 요건을 지운다. 요건의 기술과 추천 일치 기록도 DB 가 함께 지운다. 사용자의 분석 항목은 남고 요건 연결만 끊긴다. */
    @Modifying(flushAutomatically = true)
    @Query(value = "delete from posting_requirements where posting_id = :postingId", nativeQuery = true)
    void deleteRequirements(Long postingId);

    @Modifying(flushAutomatically = true)
    @Query(value = "delete from job_posting_skills where posting_id = :postingId", nativeQuery = true)
    void deleteSkills(Long postingId);

    /** 분석 항목에 인용한 공고 문장만 비운다. 판정과 보완 제안은 남긴다. */
    @Modifying(flushAutomatically = true)
    @Query(
            value = "update tailored_analysis_items set posting_quote = null where analysis_id in"
                    + " (select id from tailored_analyses where posting_id = :postingId)",
            nativeQuery = true)
    void clearPostingQuotes(Long postingId);

    @Modifying
    @Query(value = "delete from recommendation_scores where posting_id = :postingId", nativeQuery = true)
    void deleteRecommendations(Long postingId);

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
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("update JobPosting p set p.status = com.back.domain.posting.entity.PostingStatus.CLOSED"
            + " where p.status = com.back.domain.posting.entity.PostingStatus.OPEN and p.deadline < :today")
    int closeExpired(LocalDate today);
}
