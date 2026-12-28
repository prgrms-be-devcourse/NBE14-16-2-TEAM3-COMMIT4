package com.back.domain.application.dto;

import com.back.domain.document.entity.ReviewStatus;

public record ApplicationApplyToBaseResponse(
        Long documentId, NewVersion newVersion, ReviewStatus status, String reviewSkippedReason) {

    public record NewVersion(Long id, int versionNo) {}
}
