package com.back.domain.document.repository;

import java.time.LocalDateTime;

/** 베이스 문서와 그 버전의 검토 결과. */
public interface BaseDocumentInfo {

    String getDocType();

    Long getDocumentId();

    String getDocumentName();

    Long getVersionId();

    int getVersionNo();

    /** 저장된 검토 결과가 없으면 null. */
    Long getReviewId();

    String getReviewMethod();

    LocalDateTime getNormalizedAt();
}
