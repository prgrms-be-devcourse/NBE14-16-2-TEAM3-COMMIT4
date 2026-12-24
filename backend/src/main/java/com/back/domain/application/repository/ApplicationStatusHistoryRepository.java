package com.back.domain.application.repository;

import com.back.domain.application.entity.ApplicationStatusHistory;
import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

public interface ApplicationStatusHistoryRepository extends JpaRepository<ApplicationStatusHistory, Long> {

    List<ApplicationStatusHistory> findByApplicationIdOrderById(Long applicationId);

    @Query("""
            select h from ApplicationStatusHistory h
            join fetch h.application a join fetch a.posting p join fetch p.company
            where a.id = :applicationId and a.userId = :userId
            order by h.id desc
            limit 1
            """)
    Optional<ApplicationStatusHistory> findCurrent(Long applicationId, Long userId);

    @Query("""
            select new com.back.domain.application.repository.SubmittedDocumentRow(
                s.statusHistory.id, s.docType, s.versionLabel, f.originalName)
            from SubmittedDocument s join s.storedFile f
            where s.statusHistory.application.id = :applicationId
            """)
    List<SubmittedDocumentRow> findSubmittedDocuments(Long applicationId);
}
