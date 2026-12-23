package com.back.domain.application.repository;

import com.back.domain.document.entity.DocType;

public record AttachedDocumentRow(
        Long applicationId, DocType docType, String documentName, int sourceVersionNo, int lastVersionNo) {

    public boolean hasRevisionInPosting() {
        return lastVersionNo > 1;
    }
}
