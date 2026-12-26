package com.back.domain.document.service;

import com.back.domain.document.dto.DocumentDetailResponse;
import com.back.domain.document.dto.DocumentListResponse;
import com.back.domain.document.dto.StorageResponse;
import com.back.domain.document.entity.DocType;
import com.back.domain.document.entity.Document;
import com.back.domain.document.entity.ReviewStatus;
import com.back.domain.document.repository.AttachedApplicationInfo;
import com.back.domain.document.repository.BaseDocumentRepository;
import com.back.domain.document.repository.DocumentCount;
import com.back.domain.document.repository.DocumentQueryRepository;
import com.back.domain.document.repository.DocumentRepository;
import com.back.domain.document.repository.DocumentRow;
import com.back.domain.document.repository.DocumentVersionRepository;
import com.back.domain.document.repository.NormalizedDocumentRepository;
import com.back.domain.document.repository.NormalizedDocumentRepository.ReviewInfo;
import com.back.domain.document.repository.StoredFileRepository;
import com.back.domain.document.repository.VersionInfo;
import com.back.global.exception.BusinessException;
import com.back.global.exception.ErrorCode;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

/**
 * 문서 목록, 상세, 용량 조회.
 *
 * <p>StoredFile 과 DocumentVersion 엔티티를 읽지 않는다. 엔티티를 읽으면 뽑은 글자(extracted_text)까지 따라오므로 필요한 칸만
 * 뽑는 조회를 쓴다.
 *
 * <p>본문 검색이 오래 걸려도 DB 연결을 계속 잡고 있지 않게 트랜잭션 전체에 3초 제한을 둔다. 조회마다 남은 시간만큼만 기다린다. 다만 남은
 * 시간이 0.5초보다 적을 때 시작한 조회는 제한 없이 끝까지 돌아서, 전체가 3초를 넘을 수 있다.
 */
@Service
@RequiredArgsConstructor
@Transactional(readOnly = true, timeout = 3)
public class DocumentQueryService {

    private static final String ALL = "ALL";

    private final DocumentRepository documentRepository;
    private final DocumentQueryRepository documentQueryRepository;
    private final DocumentVersionRepository documentVersionRepository;
    private final StoredFileRepository storedFileRepository;
    private final BaseDocumentRepository baseDocumentRepository;
    private final NormalizedDocumentRepository normalizedDocumentRepository;
    private final ReviewStatusReader reviewStatusReader;

    public StorageResponse getStorage(Long userId) {
        return new StorageResponse(storedFileRepository.sumSizeBytes(userId), DocumentService.MAX_TOTAL_BYTES);
    }

    /** READ_COMMITTED 인 까닭은 {@link ReviewStatusReader#find} 설명에 있다. 기본값이면 그 사이 끝난 검토의 결과가 안 보인다. */
    @Transactional(readOnly = true, timeout = 3, isolation = Isolation.READ_COMMITTED)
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

        Map<Long, ReviewStatus> statuses =
                reviewStatusReader.find(versions.stream().map(VersionInfo::id).toList());
        Map<Long, ReviewInfo> reviews = normalizedDocumentRepository.findInfos(documentId).stream()
                .collect(Collectors.toMap(ReviewInfo::getVersionId, Function.identity()));

        return new DocumentDetailResponse(
                document.getId(),
                document.getDocType(),
                document.getName(),
                versions.stream()
                        .map(version -> toVersion(
                                version,
                                version.id().equals(baseVersionId),
                                attachedCounts.getOrDefault(version.id(), 0L),
                                toReview(statuses.get(version.id()), reviews.get(version.id()))))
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

    /** docType 이 null 이면 전체, query 가 비었으면 검색하지 않는다. */
    public DocumentListResponse getList(Long userId, DocType docType, String query, Long cursor, int size) {
        String keyword = query == null || query.isBlank() ? null : query.strip();

        Map<String, Long> countsByType = countByType(userId);
        long totalCount = keyword == null
                ? countsByType.get(docType == null ? ALL : docType.name())
                : documentQueryRepository.count(userId, docType, keyword);

        // 하나 더 읽어서 다음 쪽이 있는지 본다
        List<DocumentRow> rows = documentQueryRepository.findPage(userId, docType, keyword, cursor, size + 1);
        boolean hasNext = rows.size() > size;
        List<DocumentRow> page = hasNext ? rows.subList(0, size) : rows;
        String nextCursor = hasNext ? page.getLast().latestVersion().id().toString() : null;
        return new DocumentListResponse(toItems(userId, page), countsByType, nextCursor, hasNext, totalCount);
    }

    private static DocumentDetailResponse.Version toVersion(
            VersionInfo version, boolean isBase, long attachedCount, DocumentDetailResponse.Review review) {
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
                review);
    }

    /** 검토한 적이 없으면 null. */
    private static DocumentDetailResponse.Review toReview(ReviewStatus status, ReviewInfo result) {
        if (result == null) {
            return status == null ? null : new DocumentDetailResponse.Review(null, null, status);
        }
        return new DocumentDetailResponse.Review(
                result.getId(), result.getMethod(), status == null ? ReviewStatus.DONE : status);
    }

    private Map<String, Long> countByType(Long userId) {
        Map<String, Long> counts = new LinkedHashMap<>();
        counts.put(ALL, 0L);
        for (DocType type : DocType.values()) {
            counts.put(type.name(), 0L);
        }
        for (DocumentRepository.TypeCount row : documentRepository.countByType(userId)) {
            counts.put(row.getDocType().name(), row.getCount());
            counts.merge(ALL, row.getCount(), Long::sum);
        }
        return counts;
    }

    private List<DocumentListResponse.Item> toItems(Long userId, List<DocumentRow> page) {
        if (page.isEmpty()) {
            return List.of();
        }
        List<Long> ids = page.stream().map(DocumentRow::id).toList();
        Map<Long, Long> versionCounts = toMap(documentVersionRepository.countByDocument(ids, userId));
        Map<Long, Long> attachedCounts = toMap(documentRepository.countAttachedApplications(ids, userId));
        Set<Long> baseIds = baseDocumentRepository.findDocumentIds(userId);
        return page.stream()
                .map(row -> new DocumentListResponse.Item(
                        row.id(),
                        row.docType(),
                        row.name(),
                        baseIds.contains(row.id()),
                        toLatestVersion(row.latestVersion()),
                        versionCounts.get(row.id()),
                        attachedCounts.getOrDefault(row.id(), 0L)))
                .toList();
    }

    private static DocumentListResponse.LatestVersion toLatestVersion(VersionInfo version) {
        return new DocumentListResponse.LatestVersion(
                version.id(),
                version.versionNo(),
                version.fileName(),
                version.sizeBytes(),
                version.uploadedAt(),
                version.extractFailed());
    }

    private static Map<Long, Long> toMap(List<DocumentCount> counts) {
        return counts.stream().collect(Collectors.toMap(DocumentCount::getDocumentId, DocumentCount::getCount));
    }
}
