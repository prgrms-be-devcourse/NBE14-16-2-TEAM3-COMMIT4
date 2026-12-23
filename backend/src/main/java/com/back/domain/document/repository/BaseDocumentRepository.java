package com.back.domain.document.repository;

import com.back.domain.document.entity.BaseDocument;
import com.back.domain.document.entity.BaseDocumentId;
import com.back.domain.document.entity.DocType;
import java.util.Optional;
import java.util.Set;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

public interface BaseDocumentRepository extends JpaRepository<BaseDocument, BaseDocumentId> {

    /** 그 종류의 베이스 버전 id. */
    @Query("select b.documentVersion.id from BaseDocument b where b.userId = :userId and b.docType = :docType")
    Optional<Long> findVersionId(Long userId, DocType docType);

    /** 베이스 버전을 가진 문서들의 id. 종류마다 하나라 많아야 3개다. */
    @Query("select v.document.id from BaseDocument b join b.documentVersion v where b.userId = :userId")
    Set<Long> findDocumentIds(Long userId);
}
