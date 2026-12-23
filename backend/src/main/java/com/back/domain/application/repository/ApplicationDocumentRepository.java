package com.back.domain.application.repository;

import com.back.domain.application.entity.ApplicationDocument;
import java.util.List;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

public interface ApplicationDocumentRepository extends JpaRepository<ApplicationDocument, Long> {

    @Query("""
            select new com.back.domain.application.repository.AttachedDocumentRow(
                attached.application.id, attached.docType, document.name, version.versionNo, attached.lastVersionNo)
            from ApplicationDocument attached
            join attached.sourceVersion version
            join version.document document
            where attached.application.id in :applicationIds
            """)
    List<AttachedDocumentRow> findAttached(List<Long> applicationIds);
}
