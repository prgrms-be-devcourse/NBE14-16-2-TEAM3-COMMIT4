package com.back.domain.document.dto;

import java.time.OffsetDateTime;

/** 한 종류의 베이스 문서. */
public record BaseDocumentResponse(Long documentId, String documentName, Long versionId, int versionNo, Review review) {

    /**
     * 베이스 버전의 검토.
     *
     * @param status 저장된 결과가 있는 버전만 베이스가 되므로 지금은 항상 DONE 이다. 진행 중과 실패는 CM4-10 에서 만든다.
     * @param normalizedAt 검토를 마친 시각
     */
    public record Review(Long id, String method, String status, OffsetDateTime normalizedAt) {}
}
