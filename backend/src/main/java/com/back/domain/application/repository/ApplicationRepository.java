package com.back.domain.application.repository;

import com.back.domain.application.entity.Application;
import com.back.domain.application.entity.ApplicationStatus;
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

    interface StatusCount {
        ApplicationStatus getStatus();

        long getCount();
    }
}
