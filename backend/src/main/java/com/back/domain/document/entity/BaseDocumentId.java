package com.back.domain.document.entity;

/** base_documents 의 기본 키: 사용자와 문서 종류. */
public record BaseDocumentId(Long userId, DocType docType) {}
