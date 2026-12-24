package com.back.domain.application.repository;

import com.back.domain.application.entity.ApplicationDocumentVersion;
import java.util.List;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;

public interface ApplicationDocumentVersionRepository extends JpaRepository<ApplicationDocumentVersion, Long> {

    @Query(
            "select v.storedFile.id from ApplicationDocumentVersion v where v.applicationDocument.id = :applicationDocumentId")
    List<Long> findStoredFileIds(Long applicationDocumentId);

    @Modifying
    @Query("delete from ApplicationDocumentVersion v where v.applicationDocument.id = :applicationDocumentId")
    void deleteByApplicationDocumentId(Long applicationDocumentId);
}
