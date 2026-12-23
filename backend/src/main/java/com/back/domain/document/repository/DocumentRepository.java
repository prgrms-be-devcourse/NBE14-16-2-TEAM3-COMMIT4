package com.back.domain.document.repository;

import com.back.domain.document.entity.DocType;
import com.back.domain.document.entity.Document;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;

public interface DocumentRepository extends JpaRepository<Document, Long> {

    /** 내 문서만 찾는다. 남의 문서는 없는 것으로 본다. */
    Optional<Document> findByIdAndUserId(Long id, Long userId);

    boolean existsByUserIdAndDocType(Long userId, DocType docType);
}
