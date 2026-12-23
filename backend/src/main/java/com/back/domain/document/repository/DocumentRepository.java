package com.back.domain.document.repository;

import com.back.domain.document.entity.DocType;
import com.back.domain.document.entity.Document;
import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;

public interface DocumentRepository extends JpaRepository<Document, Long> {

    /** 내 문서만 찾는다. 남의 문서는 없는 것으로 본다. */
    Optional<Document> findByIdAndUserId(Long id, Long userId);

    /** 이름만 바꾸고 바뀐 행 수를 돌려준다. 업로드와 겹치지 않게 회원 행을 먼저 잠그고 부른다(lockUser). */
    @Modifying
    @Query("update Document d set d.name = :name where d.id = :id and d.userId = :userId")
    int rename(Long id, Long userId, String name);

    boolean existsByUserIdAndDocType(Long userId, DocType docType);

    /** 종류별 내 문서 수. 문서가 없는 종류는 나오지 않는다. */
    @Query("select d.docType as docType, count(d) as count from Document d where d.userId = :userId group by d.docType")
    List<TypeCount> countByType(Long userId);

    // 지원, 공고, 회사는 다른 담당의 테이블이라 엔티티 없이 SQL 로 읽기만 한다.

    /** 이 문서를 붙인 내 지원. 최근에 만든 지원부터. */
    @Query(value = """
            select a.id as applicationId, a.posting_id as postingId, c.name as companyName, p.title as postingTitle,
                   a.status as status, v.id as versionId, v.version_no as versionNo
            from document_versions v
            join application_documents ad on ad.source_version_id = v.id
            join applications a on a.id = ad.application_id
            join job_postings p on p.id = a.posting_id
            join companies c on c.id = p.company_id
            where v.document_id = :documentId and a.user_id = :userId
            order by a.created_at desc, a.id desc
            """, nativeQuery = true)
    List<AttachedApplicationInfo> findAttachedApplications(Long documentId, Long userId);

    /** 문서마다 붙인 내 지원 수. 붙인 지원이 없는 문서는 나오지 않는다. */
    @Query(value = """
            select v.document_id as documentId, count(distinct a.id) as count
            from document_versions v
            join application_documents ad on ad.source_version_id = v.id
            join applications a on a.id = ad.application_id
            where v.document_id in (:documentIds) and a.user_id = :userId
            group by v.document_id
            """, nativeQuery = true)
    List<DocumentCount> countAttachedApplications(List<Long> documentIds, Long userId);

    /** 이 문서의 버전을 붙인 모든 지원. 남의 지원도 DB 가 삭제를 막으므로 회원 조건 없이 찾는다. */
    @Query(value = """
            select v.id as versionId, a.id as applicationId, a.user_id as userId
            from document_versions v
            join application_documents ad on ad.source_version_id = v.id
            join applications a on a.id = ad.application_id
            where v.document_id = :documentId
            order by a.id
            """, nativeQuery = true)
    List<Attachment> findAttachments(Long documentId);

    interface Attachment {

        Long getVersionId();

        Long getApplicationId();

        Long getUserId();
    }

    interface TypeCount {

        DocType getDocType();

        long getCount();
    }
}
