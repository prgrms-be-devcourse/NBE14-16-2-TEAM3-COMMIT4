package com.back.domain.document.dto;

import com.back.domain.document.entity.DocumentVersion;
import com.back.domain.document.entity.ExtractStatus;

public record VersionUploadResponse(Long id, int versionNo, String fileName, boolean extractFailed) {

    public static VersionUploadResponse from(DocumentVersion version) {
        return new VersionUploadResponse(
                version.getId(),
                version.getVersionNo(),
                version.getStoredFile().getOriginalName(),
                version.getStoredFile().getExtractStatus() == ExtractStatus.FAILED);
    }
}
