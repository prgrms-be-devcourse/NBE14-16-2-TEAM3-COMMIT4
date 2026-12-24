package com.back.domain.document.repository;

import com.back.domain.document.entity.NormalizedDocument;
import com.back.domain.document.entity.ReviewMethod;
import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

public interface NormalizedDocumentRepository extends JpaRepository<NormalizedDocument, Long> {

    /** 이 버전의 검토 결과. 내 버전인지는 부르는 쪽이 먼저 확인한다. */
    Optional<NormalizedDocument> findByDocumentVersionId(Long documentVersionId);

    @Query("""
            select n from NormalizedDocument n join fetch n.documentVersion v join fetch v.document d
            where n.id = :reviewId and d.userId = :userId
            """)
    Optional<NormalizedDocument> findMine(Long reviewId, Long userId);

    /** 문서의 버전들에 저장된 검토 결과. 내 문서인지는 부르는 쪽이 먼저 확인한다. */
    @Query("""
            select n.id as id, n.documentVersion.id as versionId, n.method as method
            from NormalizedDocument n
            where n.documentVersion.document.id = :documentId
            """)
    List<ReviewInfo> findInfos(Long documentId);

    interface ReviewInfo {

        Long getId();

        Long getVersionId();

        ReviewMethod getMethod();
    }
}
