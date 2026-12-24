package com.back.domain.application.repository;

import com.back.domain.application.entity.ApplicationStatusHistory;
import java.util.List;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

public interface ApplicationStatusHistoryRepository extends JpaRepository<ApplicationStatusHistory, Long> {

    List<ApplicationStatusHistory> findByApplicationIdOrderById(Long applicationId);

    @Query("""
            select new com.back.domain.application.repository.SubmittedDocumentRow(
                s.statusHistory.id, s.docType, s.versionLabel, f.originalName)
            from SubmittedDocument s join s.storedFile f
            where s.statusHistory.application.id = :applicationId
            """)
    List<SubmittedDocumentRow> findSubmittedDocuments(Long applicationId);
}
