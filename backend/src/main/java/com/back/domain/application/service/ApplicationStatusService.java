package com.back.domain.application.service;

import com.back.domain.application.dto.ApplicationDetailResponse;
import com.back.domain.application.entity.Application;
import com.back.domain.application.entity.ApplicationDocument;
import com.back.domain.application.entity.ApplicationStatus;
import com.back.domain.application.entity.ApplicationStatusHistory;
import com.back.domain.application.repository.ApplicationDocumentRepository;
import com.back.domain.application.repository.ApplicationDocumentVersionRepository;
import com.back.domain.application.repository.ApplicationRepository;
import com.back.domain.application.repository.ApplicationStatusHistoryRepository;
import com.back.domain.document.entity.DocType;
import com.back.domain.document.entity.DocumentVersion;
import com.back.global.exception.BusinessException;
import com.back.global.exception.ErrorCode;
import java.util.List;
import java.util.Map;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
public class ApplicationStatusService {

    private static final Map<DocType, String> DOC_TYPE_NAMES =
            Map.of(DocType.RESUME, "이력서", DocType.PORTFOLIO, "포트폴리오", DocType.COVER_LETTER, "자기소개서");

    private final ApplicationRepository applicationRepository;
    private final ApplicationStatusHistoryRepository historyRepository;
    private final ApplicationDocumentRepository applicationDocumentRepository;
    private final ApplicationDocumentVersionRepository applicationDocumentVersionRepository;

    @Transactional
    public ApplicationDetailResponse changeStatus(
            Long userId, Long applicationId, ApplicationStatus status, boolean confirmNoDocuments) {
        if (applicationRepository.lockUser(userId).isEmpty()) {
            throw new BusinessException(ErrorCode.LOGIN_REQUIRED);
        }
        Application application = applicationRepository
                .findByIdAndUserId(applicationId, userId)
                .orElseThrow(() -> new BusinessException(ErrorCode.NOT_FOUND));
        if (application.getStatus() == status) {
            throw new BusinessException(ErrorCode.SAME_STATUS);
        }
        List<ApplicationDocument> toSubmit = application.isDocumentsLocked()
                ? List.of()
                : applicationDocumentRepository.findByApplicationId(applicationId);
        if (!application.isDocumentsLocked() && toSubmit.isEmpty() && !confirmNoDocuments) {
            throw new BusinessException(ErrorCode.NO_DOCUMENTS_ATTACHED);
        }
        application.changeStatus(status);
        ApplicationStatusHistory history = new ApplicationStatusHistory(application, status);
        toSubmit.forEach(slot -> submit(history, slot));
        historyRepository.save(history);
        return ApplicationDetailResponse.of(
                application,
                historyRepository.findByApplicationIdOrderById(applicationId),
                historyRepository.findSubmittedDocuments(applicationId));
    }

    private void submit(ApplicationStatusHistory history, ApplicationDocument slot) {
        DocumentVersion source = slot.getSourceVersion();
        String sourceLabel = "%s v%d".formatted(DOC_TYPE_NAMES.get(slot.getDocType()), source.getVersionNo());
        applicationDocumentVersionRepository
                .findFirstByApplicationDocumentIdOrderByVersionNoDesc(slot.getId())
                .ifPresentOrElse(
                        latest -> history.submit(
                                slot.getDocType(),
                                latest.getStoredFile(),
                                "%s → 공고 안 v%d".formatted(sourceLabel, latest.getVersionNo())),
                        () -> history.submit(slot.getDocType(), source.getStoredFile(), sourceLabel));
    }
}
