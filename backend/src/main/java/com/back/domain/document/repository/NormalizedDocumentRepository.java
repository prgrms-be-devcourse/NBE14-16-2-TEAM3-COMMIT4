package com.back.domain.document.repository;

import com.back.domain.document.entity.NormalizedDocument;
import com.back.domain.document.entity.ReviewMethod;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

public interface NormalizedDocumentRepository extends JpaRepository<NormalizedDocument, Long> {

    /** 이 버전의 검토 결과. 내 버전인지는 부르는 쪽이 먼저 확인한다. */
    Optional<NormalizedDocument> findByDocumentVersionId(Long documentVersionId);

    /** 이 버전에 저장된 결과를 만든 방법. 결과가 없으면 빈 값. */
    @Query("select n.method from NormalizedDocument n where n.documentVersion.id = :versionId")
    Optional<ReviewMethod> findMethod(Long versionId);

    /** 같은 문서에서 이 버전과 같은 파일을 쓰고 AI 결과가 있는 다른 버전. 직접 쓴 버전을 AI 로 검토하면 생긴다. */
    @Query("""
            select v.id as id, v.versionNo as versionNo
            from NormalizedDocument n join n.documentVersion v
            where n.method = com.back.domain.document.entity.ReviewMethod.AI
              and exists (select 1 from DocumentVersion mine
                          where mine.id = :versionId and mine.id <> v.id
                            and mine.document = v.document and mine.storedFile = v.storedFile)
            order by v.versionNo desc
            limit 1
            """)
    Optional<AiVersion> findAiVersionOfSameFile(Long versionId);

    // AI 호출 기록은 다른 담당의 테이블이라 엔티티 없이 SQL 로 읽기만 한다.

    /**
     * 마지막으로 끝난 AI 검토가 실패했고 그 뒤에 저장된 결과가 없는 버전. IN_PROGRESS 와 IN_PROGRESS_SKIPPING_LIMIT(첫 베이스가 될 검토)는
     * 아직 부르는 중이거나 서버가 죽어 끝을 적지 못한 줄이라 끝난 실패로 보지 않는다.
     */
    @Query(value = """
            select l.document_version_id
            from ai_call_logs l
            left join normalized_documents n on n.document_version_id = l.document_version_id
            where l.id in (select max(ended.id) from ai_call_logs ended
                           where ended.document_version_id in (:versionIds) and ended.call_type = 'BASE_REVIEW'
                             and (ended.error_code is null or ended.error_code not in ('IN_PROGRESS', 'IN_PROGRESS_SKIPPING_LIMIT'))
                           group by ended.document_version_id)
              and l.result = 'FAILED'
              and (n.id is null or l.finished_at > n.created_at)
            """, nativeQuery = true)
    List<Long> findFailedVersionIds(Collection<Long> versionIds);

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

    interface AiVersion {

        Long getId();

        int getVersionNo();
    }

    interface ReviewInfo {

        Long getId();

        Long getVersionId();

        ReviewMethod getMethod();
    }
}
