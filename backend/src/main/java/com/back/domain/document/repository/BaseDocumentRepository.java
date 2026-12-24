package com.back.domain.document.repository;

import com.back.domain.document.entity.BaseDocument;
import com.back.domain.document.entity.BaseDocumentId;
import com.back.domain.document.entity.DocType;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

public interface BaseDocumentRepository extends JpaRepository<BaseDocument, BaseDocumentId> {

    List<BaseDocument> findByUserId(Long userId);

    /** 그 종류의 베이스 버전 id. */
    @Query("select b.documentVersion.id from BaseDocument b where b.userId = :userId and b.docType = :docType")
    Optional<Long> findVersionId(Long userId, DocType docType);

    /** 베이스 버전을 가진 문서들의 id. 종류마다 하나라 많아야 3개다. */
    @Query("select v.document.id from BaseDocument b join b.documentVersion v where b.userId = :userId")
    Set<Long> findDocumentIds(Long userId);

    // 검토 결과(normalized_documents)는 CM4-10 에서 만든다. 아직 엔티티가 없어서 SQL 로 읽기만 한다.

    /** 내 베이스 문서와 검토 결과. 베이스가 없는 종류는 나오지 않는다. */
    @Query(value = """
            select b.doc_type as docType, d.id as documentId, d.name as documentName,
                   v.id as versionId, v.version_no as versionNo,
                   n.id as reviewId, n.method as reviewMethod, n.created_at as normalizedAt
            from base_documents b
            join document_versions v on v.id = b.document_version_id
            join documents d on d.id = v.document_id
            left join normalized_documents n on n.document_version_id = v.id
            where b.user_id = :userId
            """, nativeQuery = true)
    List<BaseDocumentInfo> findInfos(Long userId);

    /** 이 버전에 저장된 검토 결과 수. 0 아니면 1 이다. */
    @Query(
            value = "select count(*) from normalized_documents where document_version_id = :versionId",
            nativeQuery = true)
    long countReviews(Long versionId);
}
