package com.back.domain.application.service;

import com.back.domain.application.dto.ApplicationDocumentResponse;
import com.back.domain.application.entity.Application;
import com.back.domain.application.entity.ApplicationDocument;
import com.back.domain.application.entity.ApplicationStatus;
import com.back.domain.application.repository.ApplicationDocumentRepository;
import com.back.domain.application.repository.ApplicationDocumentVersionRepository;
import com.back.domain.application.repository.ApplicationRepository;
import com.back.domain.document.entity.DocType;
import com.back.domain.document.entity.DocumentVersion;
import com.back.domain.document.repository.DocumentVersionRepository;
import com.back.domain.document.service.StoredFileCleaner;
import com.back.global.exception.BusinessException;
import com.back.global.exception.ErrorCode;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
public class ApplicationDocumentService {

    private final ApplicationRepository applicationRepository;
    private final ApplicationDocumentRepository applicationDocumentRepository;
    private final ApplicationDocumentVersionRepository applicationDocumentVersionRepository;
    private final DocumentVersionRepository documentVersionRepository;
    private final StoredFileCleaner storedFileCleaner;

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
        applicationDocumentRepository
                .findByApplicationIdAndDocType(applicationId, docType)
                .ifPresentOrElse(
                        // 행을 지우고 새로 넣으면 JPA 가 INSERT 를 먼저 보내서 uk_application_documents_type 에 걸린다
                        slot -> {
                            deletePostingVersions(slot);
                            slot.replaceSource(version);
                        },
                        () -> applicationDocumentRepository.save(
                                new ApplicationDocument(application, docType, version)));
        return ApplicationDocumentResponse.attached(version);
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
        if (application.getStatus() != ApplicationStatus.PREPARING) {
            throw new BusinessException(ErrorCode.DOCUMENTS_LOCKED);
        }
        return application;
    }

    private void deletePostingVersions(ApplicationDocument slot) {
        List<Long> fileIds = applicationDocumentVersionRepository.findStoredFileIds(slot.getId());
        applicationDocumentVersionRepository.deleteByApplicationDocumentId(slot.getId());
        storedFileCleaner.deleteUnused(fileIds);
    }
}
