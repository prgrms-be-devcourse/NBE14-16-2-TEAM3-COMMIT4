package com.back.domain.document.dto;

import com.back.domain.document.entity.ReviewStatus;

/**
 * 문서 올리기 응답.
 *
 * @param autoBase 그 종류의 첫 문서라서, 검토 결과를 저장하면 베이스가 되는지
 * @param reviewStatus 자동 검토를 시작했으면 PROCESSING, 아니면 null
 */
public record DocumentUploadResponse(
        Long documentId, VersionUploadResponse version, boolean autoBase, ReviewStatus reviewStatus) {

    public DocumentUploadResponse withReviewStatus(ReviewStatus status) {
        return new DocumentUploadResponse(documentId, version, autoBase, status);
    }
}
