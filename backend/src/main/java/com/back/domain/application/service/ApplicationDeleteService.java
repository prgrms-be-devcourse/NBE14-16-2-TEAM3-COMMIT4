package com.back.domain.application.service;

import com.back.domain.application.dto.ApplicationDeletePreviewResponse;
import com.back.domain.application.entity.Application;
import com.back.domain.application.repository.ApplicationRepository;
import com.back.domain.document.service.StoredFileCleaner;
import com.back.global.exception.BusinessException;
import com.back.global.exception.ErrorCode;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
public class ApplicationDeleteService {

    private final ApplicationRepository applicationRepository;
    private final StoredFileCleaner storedFileCleaner;

    public ApplicationDeletePreviewResponse preview(Long userId, Long applicationId) {
        return applicationRepository
                .findDeletePreview(applicationId, userId)
                .orElseThrow(() -> new BusinessException(ErrorCode.NOT_FOUND));
    }

    @Transactional
    public void delete(Long userId, Long applicationId) {
        applicationRepository.lockUser(userId);
        Application application = applicationRepository
                .findByIdAndUserId(applicationId, userId)
                .orElseThrow(() -> new BusinessException(ErrorCode.NOT_FOUND));
        List<Long> fileIds = applicationRepository.findStoredFileIds(applicationId);
        applicationRepository.delete(application);
        storedFileCleaner.deleteUnused(fileIds);
    }
}
