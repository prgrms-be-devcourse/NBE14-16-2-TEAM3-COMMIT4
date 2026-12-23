package com.back.domain.document.service;

import com.back.domain.document.dto.DocumentDetailResponse;
import com.back.domain.document.dto.StorageResponse;
import com.back.domain.document.entity.Document;
import com.back.domain.document.repository.AttachedApplicationInfo;
import com.back.domain.document.repository.BaseDocumentRepository;
import com.back.domain.document.repository.DocumentRepository;
import com.back.domain.document.repository.DocumentVersionRepository;
import com.back.domain.document.repository.StoredFileRepository;
import com.back.domain.document.repository.VersionInfo;
import com.back.global.exception.BusinessException;
import com.back.global.exception.ErrorCode;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 문서 상세, 용량 조회.
 *
 * <p>StoredFile 과 DocumentVersion 엔티티를 읽지 않는다. 엔티티를 읽으면 뽑은 글자(extracted_text)까지 따라오므로 필요한 칸만
 * 뽑는 조회를 쓴다.
 */
@Service
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class DocumentQueryService {

    private final DocumentRepository documentRepository;
    private final DocumentVersionRepository documentVersionRepository;
    private final StoredFileRepository storedFileRepository;
    private final BaseDocumentRepository baseDocumentRepository;

    public StorageResponse getStorage(Long userId) {
        return new StorageResponse(storedFileRepository.sumSizeBytes(userId), DocumentService.MAX_TOTAL_BYTES);
    }

    public DocumentDetailResponse getDetail(Long userId, Long documentId) {
        Document document = documentRepository
                .findByIdAndUserId(documentId, userId)
                .orElseThrow(() -> new BusinessException(ErrorCode.NOT_FOUND));
        List<VersionInfo> versions = documentVersionRepository.findVersions(documentId, userId);
        Long baseVersionId = baseDocumentRepository
                .findVersionId(userId, document.getDocType())
                .orElse(null);
        List<AttachedApplicationInfo> attached = documentRepository.findAttachedApplications(documentId, userId);
        // 명세 5-9 가 칸과 문서의 종류를 맞춰 주므로 한 지원에 같은 문서가 두 번 붙지 않는다. 그래서 행 수가 곧 지원 수다
        Map<Long, Long> attachedCounts = attached.stream()
                .collect(Collectors.groupingBy(AttachedApplicationInfo::getVersionId, Collectors.counting()));

        return new DocumentDetailResponse(
                document.getId(),
                document.getDocType(),
                document.getName(),
                versions.stream()
                        .map(version -> toVersion(
                                version,
                                version.id().equals(baseVersionId),
                                attachedCounts.getOrDefault(version.id(), 0L)))
                        .toList(),
                attached.stream()
                        .map(application -> new DocumentDetailResponse.AttachedApplication(
                                application.getApplicationId(),
                                application.getPostingId(),
                                application.getCompanyName(),
                                application.getPostingTitle(),
                                application.getVersionNo(),
                                application.getStatus()))
                        .toList());
    }

    private static DocumentDetailResponse.Version toVersion(VersionInfo version, boolean isBase, long attachedCount) {
        return new DocumentDetailResponse.Version(
                version.id(),
                version.versionNo(),
                version.fileName(),
                version.sizeBytes(),
                version.uploadedAt(),
                version.memo(),
                isBase,
                version.extractFailed(),
                attachedCount,
                attachedCount == 0 && !isBase,
                null);
    }
}
