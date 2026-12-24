package com.back.domain.application.dto;

import com.back.domain.application.repository.ApplicationVersionInfo;
import com.back.domain.document.entity.DocumentVersion;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.util.List;

public record ApplicationDocumentResponse(
        Long documentId, String documentName, SourceVersion sourceVersion, List<Version> versions) {

    public static ApplicationDocumentResponse of(DocumentVersion source, List<ApplicationVersionInfo> versions) {
        return new ApplicationDocumentResponse(
                source.getDocument().getId(),
                source.getDocument().getName(),
                new SourceVersion(source.getId(), source.getVersionNo()),
                versions.stream().map(Version::from).toList());
    }

    public record SourceVersion(Long id, int versionNo) {}

    public record Version(Long id, int versionNo, String fileName, OffsetDateTime uploadedAt) {

        private static Version from(ApplicationVersionInfo info) {
            return new Version(
                    info.id(),
                    info.versionNo(),
                    info.fileName(),
                    info.createdAt().atZone(ZoneId.systemDefault()).toOffsetDateTime());
        }
    }
}
