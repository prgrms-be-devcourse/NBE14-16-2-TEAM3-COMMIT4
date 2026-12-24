package com.back.domain.application.service;

import com.back.domain.application.dto.ApplicationDetailResponse;
import com.back.domain.application.entity.Application;
import com.back.domain.application.entity.ApplicationStatus;
import com.back.domain.application.entity.ApplicationStatusHistory;
import com.back.domain.application.repository.ApplicationRepository;
import com.back.domain.application.repository.ApplicationStatusHistoryRepository;
import com.back.global.exception.BusinessException;
import com.back.global.exception.ErrorCode;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
public class ApplicationStatusService {

    private final ApplicationRepository applicationRepository;
    private final ApplicationStatusHistoryRepository historyRepository;

    @Transactional
    public ApplicationDetailResponse changeStatus(Long userId, Long applicationId, ApplicationStatus status) {
        if (applicationRepository.lockUser(userId).isEmpty()) {
            throw new BusinessException(ErrorCode.LOGIN_REQUIRED);
        }
        Application application = applicationRepository
                .findByIdAndUserId(applicationId, userId)
                .orElseThrow(() -> new BusinessException(ErrorCode.NOT_FOUND));
        if (application.getStatus() == status) {
            throw new BusinessException(ErrorCode.SAME_STATUS);
        }
        application.changeStatus(status);
        historyRepository.save(new ApplicationStatusHistory(application, status));
        return ApplicationDetailResponse.of(application, historyRepository.findByApplicationIdOrderById(applicationId));
    }
}
