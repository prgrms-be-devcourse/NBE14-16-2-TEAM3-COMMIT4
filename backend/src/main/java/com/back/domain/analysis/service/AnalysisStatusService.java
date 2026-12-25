package com.back.domain.analysis.service;

import com.back.domain.ai.entity.AiCallLog;
import com.back.domain.ai.entity.AiCallResult;
import com.back.domain.ai.entity.AiCallType;
import com.back.domain.ai.repository.AiCallLogRepository;
import com.back.domain.analysis.dto.AnalysisCurrentResponse;
import com.back.domain.analysis.dto.AnalysisCurrentResponse.Status;
import com.back.domain.analysis.entity.TailoredAnalysis;
import com.back.domain.analysis.repository.AnalysisLockRepository;
import com.back.domain.analysis.repository.AnalysisLockRepository.AnalysisLock;
import com.back.domain.analysis.repository.TailoredAnalysisRepository;
import java.time.Clock;
import java.time.Duration;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

/** 분석이 진행 중인지, 끝났는지 본다 (API 명세 0-5, 4-8). */
@Service
@RequiredArgsConstructor
public class AnalysisStatusService {

    /** 분석 한 번에 보통 걸리는 시간. 실제 AI 를 붙이면 그라파나의 걸린 시간을 보고 고친다. */
    private static final Duration USUAL_DURATION = Duration.ofSeconds(30);

    private final AiCallLogRepository callLogRepository;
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
            Duration elapsed = Duration.between(lock.get().startedAt(), LocalDateTime.now(clock));
            return new AnalysisCurrentResponse(lock.get().postingId(), Status.PENDING, null, null, percent(elapsed));
        }
        Optional<TailoredAnalysis> result = analysisRepository.findFirstByUserIdOrderByIdDesc(userId);
        // 부르기 전에 남긴 줄도 FAILED 라, 서버가 강제로 꺼져 잠금만 사라진 분석도 여기서 실패로 보인다
        Optional<AiCallLog> failure = callLogRepository
                .findFirstByUserIdAndCallTypeOrderByIdDesc(userId, AiCallType.ANALYSIS)
                .filter(log -> log.getResult() == AiCallResult.FAILED)
                .filter(log -> result.isEmpty()
                        || log.getFinishedAt().isAfter(result.get().getCreatedAt()));
        if (failure.isPresent()) {
            return new AnalysisCurrentResponse(
                    failure.get().getPostingId(),
                    Status.FAILED,
                    null,
                    offset(failure.get().getFinishedAt()),
                    null);
        }
        return result.map(this::finished).orElse(null);
    }

    /** AI 를 한 번 부를 뿐이라 실제 진행률은 알 수 없다. 지난 시간만으로 어림해서 줄어들지 않는다. */
    private static int percent(Duration elapsed) {
        long seconds = Math.max(0, elapsed.toSeconds());
        long usual = USUAL_DURATION.toSeconds();
        return (int) (seconds <= usual ? 90 * seconds / usual : Math.min(95, 90 + (seconds - usual) / 6));
    }

    private OffsetDateTime offset(LocalDateTime time) {
        return time.atZone(clock.getZone()).toOffsetDateTime();
    }

    private AnalysisCurrentResponse finished(TailoredAnalysis analysis) {
        return new AnalysisCurrentResponse(
                analysis.getPosting().getId(),
                Status.valueOf(analysis.getStatus().name()),
                analysis.getId(),
                offset(analysis.getCreatedAt()),
                100);
    }
}
