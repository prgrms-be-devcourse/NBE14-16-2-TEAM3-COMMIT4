package com.back.domain.document.repository;

import com.back.domain.document.entity.BaseDocument;
import com.back.domain.document.entity.BaseDocumentId;
import org.springframework.data.jpa.repository.JpaRepository;

public interface BaseDocumentRepository extends JpaRepository<BaseDocument, BaseDocumentId> {}
