package com.back.domain.application.service;

import com.back.domain.analysis.repository.TailoredAnalysisRepository;
import com.back.domain.application.dto.ApplicationDetailResponse;
import com.back.domain.application.dto.ApplicationDocumentResponse;
import com.back.domain.application.entity.Application;
import com.back.domain.application.entity.ApplicationDocument;
import com.back.domain.application.repository.ApplicationDocumentRepository;
import com.back.domain.application.repository.ApplicationDocumentVersionRepository;
import com.back.domain.application.repository.ApplicationRepository;
import com.back.domain.application.repository.ApplicationStatusHistoryRepository;
import com.back.domain.document.entity.DocType;
import com.back.domain.posting.service.PostingQueryService;
import com.back.domain.schedule.entity.Schedule;
import com.back.domain.schedule.repository.ScheduleRepository;
import com.back.global.exception.BusinessException;
import com.back.global.exception.ErrorCode;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class ApplicationDetailService {

    private final ApplicationRepository applicationRepository;
    private final ApplicationStatusHistoryRepository historyRepository;
    private final ApplicationDocumentRepository applicationDocumentRepository;
    private final ApplicationDocumentVersionRepository applicationDocumentVersionRepository;
    private final ScheduleRepository scheduleRepository;
    private final PostingQueryService postingQueryService;
    private final TailoredAnalysisRepository analysisRepository;

    public ApplicationDetailResponse getDetail(Long userId, Long applicationId) {
        Application application = applicationRepository
                .findByIdAndUserId(applicationId, userId)
                .orElseThrow(() -> new BusinessException(ErrorCode.NOT_FOUND));
        List<Schedule> schedules = scheduleRepository.findByApplicationId(applicationId);
        return ApplicationDetailResponse.of(
                application,
                historyRepository.findByApplicationIdOrderById(applicationId),
                historyRepository.findSubmittedDocuments(applicationId),
                schedules,
                scheduleRepository.findOverlappingIds(schedules),
                postingQueryService
                        .summarize(userId, List.of(application.getPosting()))
                        .getFirst(),
                documentsOf(applicationId),
                analysisRepository.findByApplicationIdOrderByIdDesc(applicationId));
    }

    private Map<DocType, ApplicationDocumentResponse> documentsOf(Long applicationId) {
        return applicationDocumentRepository.findByApplicationId(applicationId).stream()
                .collect(Collectors.toMap(
                        ApplicationDocument::getDocType,
                        slot -> ApplicationDocumentResponse.of(
                                slot.getSourceVersion(),
                                applicationDocumentVersionRepository.findVersions(applicationId, slot.getDocType()))));
    }
}
