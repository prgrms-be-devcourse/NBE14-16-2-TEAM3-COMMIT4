package com.back.domain.application.repository;

import com.back.domain.application.entity.ApplicationDocumentVersion;
import com.back.domain.document.entity.DocType;
import com.back.domain.document.repository.StoredFileInfo;
import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;

public interface ApplicationDocumentVersionRepository extends JpaRepository<ApplicationDocumentVersion, Long> {

    Optional<ApplicationDocumentVersion> findFirstByApplicationDocumentIdOrderByVersionNoDesc(
            Long applicationDocumentId);

    Optional<ApplicationDocumentVersion> findByIdAndApplicationDocumentApplicationUserId(Long id, Long userId);

    @Query(
            "select v.storedFile.id from ApplicationDocumentVersion v where v.applicationDocument.id = :applicationDocumentId")
    List<Long> findStoredFileIds(Long applicationDocumentId);

    @Modifying
    @Query("delete from ApplicationDocumentVersion v where v.applicationDocument.id = :applicationDocumentId")
    void deleteByApplicationDocumentId(Long applicationDocumentId);

    @Query("""
            select new com.back.domain.document.repository.StoredFileInfo(f.storageKey, f.originalName, f.mimeType)
            from ApplicationDocumentVersion v join v.storedFile f
            where v.id = :versionId and v.applicationDocument.application.userId = :userId
            """)
    Optional<StoredFileInfo> findFileInfo(Long versionId, Long userId);

    @Query("""
            select new com.back.domain.application.repository.ApplicationVersionInfo(
                v.id, v.versionNo, f.originalName, v.createdAt)
            from ApplicationDocumentVersion v join v.storedFile f
            where v.applicationDocument.application.id = :applicationId and v.applicationDocument.docType = :docType
            order by v.versionNo desc
            """)
    List<ApplicationVersionInfo> findVersions(Long applicationId, DocType docType);

    /** 지원의 공고 안 버전 전부를 종류에 상관없이 한 번에, 최신 버전 순으로. */
    @Query("""
            select new com.back.domain.application.repository.ApplicationVersionChoice(
                v.applicationDocument.docType, v.id, v.versionNo, f.extractStatus)
            from ApplicationDocumentVersion v join v.storedFile f
            where v.applicationDocument.application.id = :applicationId
            order by v.versionNo desc
            """)
    List<ApplicationVersionChoice> findChoices(Long applicationId);
}
