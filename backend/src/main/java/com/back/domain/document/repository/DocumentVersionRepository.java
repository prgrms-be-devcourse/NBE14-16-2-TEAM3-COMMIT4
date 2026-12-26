package com.back.domain.document.repository;

import com.back.domain.document.entity.DocumentVersion;
import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

public interface DocumentVersionRepository extends JpaRepository<DocumentVersion, Long> {

    @EntityGraph(attributePaths = "document")
    Optional<DocumentVersion> findByIdAndDocumentUserId(Long id, Long userId);

    /** 내 버전의 파일 정보. 뽑은 글자(extracted_text)는 클 수 있어서 필요한 칸만 읽는다. */
    @Query("""
            select new com.back.domain.document.repository.StoredFileInfo(f.storageKey, f.originalName, f.mimeType)
            from DocumentVersion v join v.storedFile f
            where v.id = :versionId and v.document.userId = :userId
            """)
    Optional<StoredFileInfo> findFileInfo(Long versionId, Long userId);

    /** 내 문서의 버전들. 최신 순. */
    @Query("""
            select new com.back.domain.document.repository.VersionInfo(
                v.id, v.versionNo, f.originalName, f.sizeBytes, v.createdAt, v.memo, f.extractStatus)
            from DocumentVersion v join v.storedFile f
            where v.document.id = :documentId and v.document.userId = :userId
            order by v.versionNo desc
            """)
    List<VersionInfo> findVersions(Long documentId, Long userId);

    /** 내 문서의 버전 가운데 받은 id 의 것. 본문은 읽지 않고 글자 수만 센다. */
    @Query("""
            select new com.back.domain.document.repository.VersionTextInfo(
                v.id, v.versionNo, f.extractStatus, length(f.extractedText))
            from DocumentVersion v join v.storedFile f
            where v.id in :versionIds and v.document.id = :documentId and v.document.userId = :userId
            """)
    List<VersionTextInfo> findTextInfos(Long documentId, Long userId, List<Long> versionIds);

    /** 뽑은 글자. 아주 클 수 있어서 내 문서인지와 길이는 부르는 쪽이 findTextInfos 로 먼저 확인한다. */
    @Query("select f.extractedText from DocumentVersion v join v.storedFile f where v.id = :versionId")
    Optional<String> findExtractedText(Long versionId);

    /** 뽑은 글자의 앞부분. 버전이 없거나 글자를 뽑지 못했으면 빈 값. */
    @Query(
            "select substring(f.extractedText, 1, :length) from DocumentVersion v join v.storedFile f where v.id = :versionId")
    Optional<String> findTextHead(Long versionId, int length);

    /** 문서의 모든 버전과 파일 id. 내 문서인지는 부르는 쪽이 먼저 확인한다. */
    @Query("""
            select new com.back.domain.document.repository.VersionFile(v.id, v.storedFile.id)
            from DocumentVersion v
            where v.document.id = :documentId
            """)
    List<VersionFile> findVersionFiles(Long documentId);

    /** 내 문서마다 남아 있는 버전 수. */
    @Query("""
            select v.document.id as documentId, count(v) as count
            from DocumentVersion v
            where v.document.id in :documentIds and v.document.userId = :userId
            group by v.document.id
            """)
    List<DocumentCount> countByDocument(List<Long> documentIds, Long userId);

    /** 베이스로 쓸 수 있는 종류(ETC 제외)의 내 문서 버전 전부. 최신 문서, 최신 버전 순이다. */
    @Query("""
            select new com.back.domain.document.repository.VersionChoice(
                d.docType, d.name, v.id, v.versionNo, f.extractStatus)
            from DocumentVersion v join v.document d join v.storedFile f
            where d.userId = :userId and d.docType <> com.back.domain.document.entity.DocType.ETC
            order by d.id desc, v.versionNo desc
            """)
    List<VersionChoice> findChoices(Long userId);
}
