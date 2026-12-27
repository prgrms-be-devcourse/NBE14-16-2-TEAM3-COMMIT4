package com.back.domain.document.service;

import com.back.domain.document.dto.DocumentDeleteResponse;
import com.back.domain.document.entity.Document;
import com.back.domain.document.repository.BaseDocumentRepository;
import com.back.domain.document.repository.DocumentRepository;
import com.back.domain.document.repository.DocumentRepository.Attachment;
import com.back.domain.document.repository.DocumentVersionRepository;
import com.back.domain.document.repository.StoredFileRepository;
import com.back.domain.document.repository.VersionFile;
import com.back.domain.recommendation.event.RecommendationStale;
import com.back.global.exception.BusinessException;
import com.back.global.exception.ErrorCode;
import java.util.List;
import java.util.Map;
import lombok.RequiredArgsConstructor;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 문서와 버전 삭제.
 *
 * <p>회원 행을 먼저 잠가서 같은 사용자의 업로드와 삭제가 한 번에 하나씩 처리된다. 파일은 가리키는 행을 모두 지운 뒤 마지막에 정리한다.
 */
@Service
@RequiredArgsConstructor
@Transactional
public class DocumentDeleteService {

    private final DocumentRepository documentRepository;
    private final DocumentVersionRepository documentVersionRepository;
    private final BaseDocumentRepository baseDocumentRepository;
    private final StoredFileRepository storedFileRepository;
    private final StoredFileCleaner storedFileCleaner;
    private final ApplicationEventPublisher eventPublisher;

    /** 마지막 남은 버전이면 문서도 함께 지운다. */
    public void deleteVersion(Long userId, Long documentId, Long versionId) {
        Document document = lockAndFind(userId, documentId);
        List<VersionFile> versions = documentVersionRepository.findVersionFiles(documentId);
        VersionFile target = versions.stream()
                .filter(version -> version.versionId().equals(versionId))
                .findFirst()
                .orElseThrow(() -> new BusinessException(ErrorCode.NOT_FOUND));
        List<Attachment> attachments = documentRepository.findAttachments(documentId).stream()
                .filter(attachment -> attachment.getVersionId().equals(versionId))
                .toList();
        checkNotAttached(ErrorCode.VERSION_ATTACHED, userId, attachments);
        if (versionId.equals(findBaseVersionId(document))) {
            throw new BusinessException(ErrorCode.VERSION_IS_BASE);
        }

        if (versions.size() == 1) {
            documentRepository.delete(document); // 버전은 DB 가 함께 지운다 (CASCADE)
        } else {
            documentVersionRepository.deleteById(versionId);
        }
        storedFileCleaner.deleteUnused(List.of(target.storedFileId()));
    }

    public DocumentDeleteResponse deleteDocument(Long userId, Long documentId) {
        Document document = lockAndFind(userId, documentId);
        checkNotAttached(ErrorCode.DOCUMENT_ATTACHED, userId, documentRepository.findAttachments(documentId));
        List<VersionFile> versions = documentVersionRepository.findVersionFiles(documentId);
        Long baseVersionId = findBaseVersionId(document);
        boolean isBase =
                versions.stream().anyMatch(version -> version.versionId().equals(baseVersionId));

        documentRepository.delete(document); // 버전, 베이스, 검토 결과는 DB 가 함께 지운다 (CASCADE)
        storedFileCleaner.deleteUnused(
                versions.stream().map(VersionFile::storedFileId).toList());
        if (isBase) {
            eventPublisher.publishEvent(new RecommendationStale.User(userId));
        }
        return new DocumentDeleteResponse(isBase ? document.getDocType() : null);
    }

    private Document lockAndFind(Long userId, Long documentId) {
        // 잠금이 트랜잭션의 첫 조회여야 한다 (lockUser 설명 참고)
        if (storedFileRepository.lockUser(userId).isEmpty()) {
            throw new BusinessException(ErrorCode.LOGIN_REQUIRED); // 로그인한 뒤 탈퇴한 사용자
        }
        return documentRepository
                .findByIdAndUserId(documentId, userId)
                .orElseThrow(() -> new BusinessException(ErrorCode.NOT_FOUND));
    }

    private Long findBaseVersionId(Document document) {
        return baseDocumentRepository
                .findVersionId(document.getUserId(), document.getDocType())
                .orElse(null);
    }

    /** 남의 지원이 가리켜도 지울 수 없지만, 알려 주는 것은 내 지원의 id 뿐이다. */
    private static void checkNotAttached(ErrorCode errorCode, Long userId, List<Attachment> attachments) {
        if (attachments.isEmpty()) {
            return;
        }
        List<Long> applicationIds = attachments.stream()
                .filter(attachment -> attachment.getUserId().equals(userId))
                .map(Attachment::getApplicationId)
                .distinct()
                .toList();
        throw new BusinessException(errorCode, Map.of("applicationIds", applicationIds));
    }
}
