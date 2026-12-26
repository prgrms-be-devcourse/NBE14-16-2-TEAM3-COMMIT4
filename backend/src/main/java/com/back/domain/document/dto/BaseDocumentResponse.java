package com.back.domain.document.dto;

import com.back.domain.document.entity.ReviewStatus;
import java.time.OffsetDateTime;

/** 한 종류의 베이스 문서. */
public record BaseDocumentResponse(Long documentId, String documentName, Long versionId, int versionNo, Review review) {

    /**
     * 베이스 버전의 검토.
     *
     * @param status 직접 쓴 결과가 있는 베이스를 AI 로 검토하면 PROCESSING 이나 FAILED 가 될 수 있다. 그때도 저장된 결과는 그대로다
     * @param normalizedAt 검토를 마친 시각
     */
    public record Review(Long id, String method, ReviewStatus status, OffsetDateTime normalizedAt) {}
}
