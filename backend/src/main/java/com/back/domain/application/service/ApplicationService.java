package com.back.domain.application.service;

import com.back.domain.application.dto.ApplicationSummaryResponse;
import com.back.domain.application.entity.Application;
import com.back.domain.application.repository.ApplicationDocumentRepository;
import com.back.domain.application.repository.ApplicationRepository;
import com.back.domain.posting.entity.JobPosting;
import com.back.domain.posting.repository.JobPostingRepository;
import com.back.global.exception.BusinessException;
import com.back.global.exception.ErrorCode;
import java.util.List;
import java.util.Map;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
public class ApplicationService {

    private final JobPostingRepository postingRepository;
    private final ApplicationCreator applicationCreator;
    private final ApplicationRepository applicationRepository;
    private final ApplicationDocumentRepository applicationDocumentRepository;

    // @Transactional 을 붙이지 않는다. 공고 조회와 한 트랜잭션이 되면 그 조회가 잠그기 전의 스냅샷을 만든다.
    public ApplicationSummaryResponse save(Long userId, Long postingId) {
        JobPosting posting = postingRepository
                .findVisibleWithCompany(postingId, userId)
                .orElseThrow(() -> new BusinessException(ErrorCode.NOT_FOUND));
        ApplicationCreator.Result result = applicationCreator.create(userId, posting);
        if (!result.created()) {
            throw new BusinessException(
                    ErrorCode.ALREADY_SAVED,
                    Map.of("applicationId", result.application().getId()));
        }
        return ApplicationSummaryResponse.of(result.application(), List.of());
    }

    @Transactional
    public ApplicationSummaryResponse changeDeadlineAlert(Long userId, Long applicationId, boolean on) {
        Application application = applicationRepository
                .findByIdAndUserId(applicationId, userId)
                .orElseThrow(() -> new BusinessException(ErrorCode.NOT_FOUND));
        application.changeDeadlineAlert(on);
        return ApplicationSummaryResponse.of(
                application, applicationDocumentRepository.findAttached(List.of(applicationId)));
    }
}
