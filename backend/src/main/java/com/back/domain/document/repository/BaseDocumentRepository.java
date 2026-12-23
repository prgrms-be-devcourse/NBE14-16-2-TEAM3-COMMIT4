package com.back.domain.document.repository;

import com.back.domain.document.entity.BaseDocument;
import com.back.domain.document.entity.BaseDocumentId;
import com.back.domain.document.entity.DocType;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

public interface BaseDocumentRepository extends JpaRepository<BaseDocument, BaseDocumentId> {

    /** 그 종류의 베이스 버전 id. */
    @Query("select b.documentVersion.id from BaseDocument b where b.userId = :userId and b.docType = :docType")
    Optional<Long> findVersionId(Long userId, DocType docType);
}
