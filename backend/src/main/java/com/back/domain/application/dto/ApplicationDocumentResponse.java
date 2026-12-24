package com.back.domain.application.dto;

import com.back.domain.document.entity.DocumentVersion;
import java.util.List;

public record ApplicationDocumentResponse(
        Long documentId, String documentName, SourceVersion sourceVersion, List<Object> versions) {

    public static ApplicationDocumentResponse attached(DocumentVersion source) {
        return new ApplicationDocumentResponse(
                source.getDocument().getId(),
                source.getDocument().getName(),
                new SourceVersion(source.getId(), source.getVersionNo()),
                List.of());
    }

    public record SourceVersion(Long id, int versionNo) {}
}
