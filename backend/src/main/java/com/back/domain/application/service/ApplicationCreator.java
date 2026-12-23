package com.back.domain.application.service;

import com.back.domain.analysis.repository.TailoredAnalysisRepository;
import com.back.domain.application.entity.Application;
import com.back.domain.application.entity.ApplicationStatusHistory;
import com.back.domain.application.repository.ApplicationRepository;
import com.back.domain.application.repository.ApplicationStatusHistoryRepository;
import com.back.domain.posting.entity.JobPosting;
import com.back.global.exception.BusinessException;
import com.back.global.exception.ErrorCode;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** 지원을 만든다. 공고 담기(5-1)와 공고 가져오기(2-4)가 함께 쓴다. */
@Service
@RequiredArgsConstructor
public class ApplicationCreator {

    private final ApplicationRepository applicationRepository;
    private final ApplicationStatusHistoryRepository historyRepository;
    private final TailoredAnalysisRepository analysisRepository;

    /**
     * 지원과 PREPARING 이력을 넣고, 담기 전에 한 분석을 연결한다. 이미 담은 공고면 아무것도 바꾸지 않고 그 지원을 돌려준다. 공고
     * 가져오기는 에러 대신 그 지원을 받아야 해서 ALREADY_SAVED 는 부르는 쪽이 정한다.
     *
     * <p>{@code posting} 은 이 사용자가 볼 수 있는 공고여야 한다. 여기서는 다시 확인하지 않는다.
     *
     * <p>부르는 쪽의 트랜잭션이 있으면 거기에 함께한다. 그 트랜잭션이 이미 무언가를 읽었다면 REPEATABLE READ 스냅샷이 잠그기 전의
     * 것이라, 잠금이 중복을 막지 못한다. 그때는 uk_applications_user_posting 이 마지막으로 막고 트랜잭션 전체가 실패한다.
     *
     * <p>이미 있던 지원의 {@code posting} 은 지연 로딩이라 트랜잭션 밖에서는 읽을 수 없다.
     */
    @Transactional
    public Result create(Long userId, JobPosting posting) {
        // 잠금이 트랜잭션의 첫 조회여야 한다 (lockUser 설명 참고)
        if (applicationRepository.lockUser(userId).isEmpty()) {
            throw new BusinessException(ErrorCode.LOGIN_REQUIRED); // 로그인한 뒤 탈퇴한 사용자
        }
        return applicationRepository
                .findByUserIdAndPostingId(userId, posting.getId())
                .map(existing -> new Result(existing, false))
                .orElseGet(() -> new Result(insert(userId, posting), true));
    }

    private Application insert(Long userId, JobPosting posting) {
        Application application = applicationRepository.save(new Application(userId, posting));
        historyRepository.save(new ApplicationStatusHistory(application, application.getStatus()));
        analysisRepository.linkApplication(userId, posting.getId(), application.getId());
        return application;
    }

    /** created 가 false 면 전부터 있던 지원이다. */
    public record Result(Application application, boolean created) {}
}
