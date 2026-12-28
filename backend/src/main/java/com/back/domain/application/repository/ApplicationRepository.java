package com.back.domain.application.repository;

import com.back.domain.application.dto.ApplicationDeletePreviewResponse;
import com.back.domain.application.entity.Application;
import com.back.domain.application.entity.ApplicationStatus;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

public interface ApplicationRepository extends JpaRepository<Application, Long> {

    /** 트랜잭션의 첫 조회여야 한다. 다른 조회를 먼저 하면 MySQL 이 잠그기 전의 옛 목록을 보여 줄 수 있다. */
    @Query(value = "select id from users where id = :userId for update", nativeQuery = true)
    Optional<Long> lockUser(Long userId);

    @EntityGraph(attributePaths = "posting.company")
    Optional<Application> findByUserIdAndPostingId(Long userId, Long postingId);

    @EntityGraph(attributePaths = "posting.company")
    Optional<Application> findByIdAndUserId(Long id, Long userId);

    @EntityGraph(attributePaths = "posting.company")
    List<Application> findByUserIdOrderByIdDesc(Long userId);

    /** 공고를 담은 회원을 알림에 쓸 값과 함께 한 번에 읽는다. 최종 합격, 불합격으로 끝난 지원은 뺀다. */
    @Query("""
            select a.userId as userId, a.id as applicationId,
                   a.posting.company.name as companyName, a.posting.title as postingTitle
            from Application a
            where a.posting.id = :postingId
              and a.status not in (
                  com.back.domain.application.entity.ApplicationStatus.FINAL_PASSED,
                  com.back.domain.application.entity.ApplicationStatus.REJECTED)
            order by a.id
            """)
    List<Holder> findHolders(Long postingId);

    @EntityGraph(attributePaths = "posting.company")
    @Query("""
            select a from Application a
            where a.posting.deadline in :deadlines
              and a.createdAt < :before
              and a.deadlineAlertOn = true
              and a.status not in (FINAL_PASSED, REJECTED)
            order by a.id
            """)
    List<Application> findDeadlineAlertTargets(Collection<LocalDate> deadlines, LocalDateTime before);

    @Query("select a.status as status, count(a) as count from Application a where a.userId = :userId group by a.status")
    List<StatusCount> countByStatus(Long userId);

    @Query("""
            select v.storedFile.id from ApplicationDocumentVersion v
            where v.applicationDocument.application.id = :applicationId
            union
            select s.storedFile.id from SubmittedDocument s
            where s.statusHistory.application.id = :applicationId
            """)
    List<Long> findStoredFileIds(Long applicationId);

    @Query("""
            select new com.back.domain.application.dto.ApplicationDeletePreviewResponse(
                (select count(d) from ApplicationDocument d where d.application = a),
                (select count(v) from ApplicationDocumentVersion v where v.applicationDocument.application = a),
                (select count(s) from Schedule s where s.application = a),
                (select count(h) from ApplicationStatusHistory h where h.application = a),
                (select count(t) from TailoredAnalysis t where t.applicationId = a.id),
                (select count(f) from StoredFile f
                 where f.userId = a.userId
                   and (exists (select 1 from ApplicationDocumentVersion v
                                where v.storedFile = f and v.applicationDocument.application = a)
                        or exists (select 1 from SubmittedDocument s
                                   where s.storedFile = f and s.statusHistory.application = a))
                   and not exists (select 1 from DocumentVersion v where v.storedFile = f)
                   and not exists (select 1 from ApplicationDocumentVersion v
                                   where v.storedFile = f and v.applicationDocument.application <> a)
                   and not exists (select 1 from SubmittedDocument s
                                   where s.storedFile = f and s.statusHistory.application <> a)))
            from Application a
            where a.id = :applicationId and a.userId = :userId
            """)
    Optional<ApplicationDeletePreviewResponse> findDeletePreview(Long applicationId, Long userId);

    interface Holder {
        long getUserId();

        long getApplicationId();

        String getCompanyName();

        String getPostingTitle();
    }

    interface StatusCount {
        ApplicationStatus getStatus();

        long getCount();
    }
}
