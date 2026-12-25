package com.back.domain.analysis.service;

import com.back.domain.analysis.dto.AnalysisCurrentResponse;
import com.back.domain.analysis.dto.AnalysisCurrentResponse.Status;
import com.back.domain.analysis.entity.TailoredAnalysis;
import com.back.domain.analysis.repository.AnalysisLockRepository;
import com.back.domain.analysis.repository.AnalysisLockRepository.AnalysisLock;
import com.back.domain.analysis.repository.TailoredAnalysisRepository;
import java.time.Clock;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

/** 분석이 진행 중인지, 끝났는지 본다 (API 명세 0-5, 4-8). */
@Service
@RequiredArgsConstructor
public class AnalysisStatusService {

    private final AnalysisLockRepository lockRepository;
    private final TailoredAnalysisRepository analysisRepository;
    private final Clock clock;

    /**
     * 분석한 적이 없으면 null.
     *
     * <p>잠금을 DB 보다 먼저 읽는다. 잠금은 결과를 커밋한 뒤에 풀리므로, 결과를 먼저 읽으면 그 사이 끝난 분석이 "한 적 없음"으로 보인다.
     * Redis 를 못 읽으면 그대로 실패시킨다. 진행 중이 아닌 것으로 보면 돌고 있는 분석이 실패로 보인다.
     */
    public AnalysisCurrentResponse current(Long userId) {
        Optional<AnalysisLock> lock = lockRepository.find(userId);
        if (lock.isPresent()) {
            return new AnalysisCurrentResponse(lock.get().postingId(), Status.PENDING, null, null);
        }
        return analysisRepository
                .findFirstByUserIdOrderByIdDesc(userId)
                .map(this::finished)
                .orElse(null);
    }

    private AnalysisCurrentResponse finished(TailoredAnalysis analysis) {
        return new AnalysisCurrentResponse(
                analysis.getPosting().getId(),
                Status.valueOf(analysis.getStatus().name()),
                analysis.getId(),
                analysis.getCreatedAt().atZone(clock.getZone()).toOffsetDateTime());
    }
}
