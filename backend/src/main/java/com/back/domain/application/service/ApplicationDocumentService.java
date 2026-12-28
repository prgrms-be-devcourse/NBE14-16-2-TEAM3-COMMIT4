package com.back.domain.application.service;

import com.back.domain.application.dto.ApplicationApplyToBaseResponse;
import com.back.domain.application.dto.ApplicationDocumentResponse;
import com.back.domain.application.dto.ApplicationVersionUploadResponse;
import com.back.domain.application.entity.Application;
import com.back.domain.application.entity.ApplicationDocument;
import com.back.domain.application.entity.ApplicationDocumentVersion;
import com.back.domain.application.repository.ApplicationDocumentRepository;
import com.back.domain.application.repository.ApplicationDocumentVersionRepository;
import com.back.domain.application.repository.ApplicationRepository;
import com.back.domain.document.dto.DocumentUploadRequest;
import com.back.domain.document.dto.DocumentUploadResponse;
import com.back.domain.document.entity.DocType;
import com.back.domain.document.entity.Document;
import com.back.domain.document.entity.DocumentVersion;
import com.back.domain.document.repository.BaseDocumentRepository;
import com.back.domain.document.repository.DocumentVersionRepository;
import com.back.domain.document.service.DocumentAiReviewService;
import com.back.domain.document.service.DocumentAiReviewService.AutoReview;
import com.back.domain.document.service.DocumentService;
import com.back.domain.document.service.DocumentService.DownloadFile;
import com.back.domain.document.service.StoredFileCleaner;
import com.back.global.exception.BusinessException;
import com.back.global.exception.ErrorCode;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.multipart.MultipartFile;

@Service
@RequiredArgsConstructor
public class ApplicationDocumentService {

    private final ApplicationRepository applicationRepository;
    private final ApplicationDocumentRepository applicationDocumentRepository;
    private final ApplicationDocumentVersionRepository applicationDocumentVersionRepository;
    private final DocumentVersionRepository documentVersionRepository;
    private final BaseDocumentRepository baseDocumentRepository;
    private final StoredFileCleaner storedFileCleaner;
    private final DocumentService documentService;
    private final DocumentAiReviewService documentAiReviewService;
    private final TransactionTemplate transactionTemplate;

    @Transactional
    public ApplicationDocumentResponse attach(Long userId, Long applicationId, DocType docType, Long versionId) {
        rejectEtc(docType);
        lockUser(userId);
        Application application = findEditable(userId, applicationId);
        DocumentVersion version = documentVersionRepository
                .findByIdAndDocumentUserId(versionId, userId)
                .orElseThrow(() -> new BusinessException(ErrorCode.NOT_FOUND));
        if (version.getDocument().getDocType() != docType) {
            throw new BusinessException(ErrorCode.DOC_TYPE_MISMATCH);
        }
        putInSlot(application, docType, version);
        return ApplicationDocumentResponse.of(
                version, applicationDocumentVersionRepository.findVersions(applicationId, docType));
    }

    @Transactional
    public void detach(Long userId, Long applicationId, DocType docType) {
        rejectEtc(docType);
        lockUser(userId);
        findEditable(userId, applicationId);
        applicationDocumentRepository
                .findByApplicationIdAndDocType(applicationId, docType)
                .ifPresent(slot -> {
                    deletePostingVersions(slot);
                    applicationDocumentRepository.delete(slot);
                });
    }

    public ApplicationVersionUploadResponse uploadVersion(
            Long userId, Long applicationId, DocType docType, MultipartFile file) {
        rejectEtc(docType);
        findEditableSlot(userId, applicationId, docType);
        return documentService.storeFile(userId, file, storedFile -> {
            ApplicationDocument slot = findEditableSlot(userId, applicationId, docType);
            ApplicationDocumentVersion version = applicationDocumentVersionRepository.save(
                    new ApplicationDocumentVersion(slot, slot.nextVersionNo(), storedFile));
            Long documentId = slot.getSourceVersion().getDocument().getId();
            return new ApplicationVersionUploadResponse(
                    version.getId(),
                    version.getVersionNo(),
                    storedFile.getOriginalName(),
                    baseDocumentRepository.findDocumentIds(userId).contains(documentId));
        });
    }

    public DocumentUploadResponse uploadAndAttach(
            Long userId, Long applicationId, DocType docType, DocumentUploadRequest request) {
        rejectEtc(docType);
        findEditable(userId, applicationId);
        return documentService.upload(
                userId, docType, request, version -> putInSlot(findEditable(userId, applicationId), docType, version));
    }

    public ApplicationApplyToBaseResponse applyToBase(Long userId, Long versionId) {
        DocumentVersion added = transactionTemplate.execute(tx -> {
            lockUser(userId);
            ApplicationDocumentVersion postingVersion = applicationDocumentVersionRepository
                    .findByIdAndApplicationDocumentApplicationUserId(versionId, userId)
                    .orElseThrow(() -> new BusinessException(ErrorCode.NOT_FOUND));
            Document document =
                    postingVersion.getApplicationDocument().getSourceVersion().getDocument();
            return documentVersionRepository.save(
                    new DocumentVersion(document, document.nextVersionNo(), postingVersion.getStoredFile(), null));
        });
        // 검토는 새 버전을 커밋한 뒤에 시작한다. 시작하지 못해도 버전은 남는다
        AutoReview review = documentAiReviewService.startIfPossible(userId, added.getId());
        return new ApplicationApplyToBaseResponse(
                added.getDocument().getId(),
                new ApplicationApplyToBaseResponse.NewVersion(added.getId(), added.getVersionNo()),
                review.status(),
                review.skipped() == null ? null : review.skipped().getCode());
    }

    public DownloadFile download(Long userId, Long versionId) {
        return applicationDocumentVersionRepository
                .findFileInfo(versionId, userId)
                .map(documentService::open)
                .orElseThrow(() -> new BusinessException(ErrorCode.NOT_FOUND));
    }

    private static void rejectEtc(DocType docType) {
        if (docType == DocType.ETC) {
            throw new BusinessException(ErrorCode.INVALID_INPUT);
        }
    }

    private void lockUser(Long userId) {
        if (applicationRepository.lockUser(userId).isEmpty()) {
            throw new BusinessException(ErrorCode.LOGIN_REQUIRED);
        }
    }

    private Application findEditable(Long userId, Long applicationId) {
        Application application = applicationRepository
                .findByIdAndUserId(applicationId, userId)
                .orElseThrow(() -> new BusinessException(ErrorCode.NOT_FOUND));
        if (application.isDocumentsLocked()) {
            throw new BusinessException(ErrorCode.DOCUMENTS_LOCKED);
        }
        return application;
    }

    private ApplicationDocument findEditableSlot(Long userId, Long applicationId, DocType docType) {
        findEditable(userId, applicationId);
        return applicationDocumentRepository
                .findByApplicationIdAndDocType(applicationId, docType)
                .orElseThrow(() -> new BusinessException(ErrorCode.NOT_FOUND));
    }

    private void putInSlot(Application application, DocType docType, DocumentVersion version) {
        applicationDocumentRepository
                .findByApplicationIdAndDocType(application.getId(), docType)
                .ifPresentOrElse(
                        slot -> {
                            if (slot.getSourceVersion().getId().equals(version.getId())) {
                                return;
                            }
                            deletePostingVersions(slot);
                            // 행을 지우고 새로 넣으면 JPA 가 INSERT 를 먼저 보내서 uk_application_documents_type 에 걸린다
                            slot.replaceSource(version);
                        },
                        () -> applicationDocumentRepository.save(
                                new ApplicationDocument(application, docType, version)));
    }

    private void deletePostingVersions(ApplicationDocument slot) {
        List<Long> fileIds = applicationDocumentVersionRepository.findStoredFileIds(slot.getId());
        applicationDocumentVersionRepository.deleteByApplicationDocumentId(slot.getId());
        storedFileCleaner.deleteUnused(fileIds);
    }
}
