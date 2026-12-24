package com.back.domain.posting.requirement;

import com.back.domain.posting.repository.JobPostingRepository;
import com.back.domain.posting.requirement.RequirementOrganizer.Outcome;
import jakarta.annotation.PreDestroy;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * 10분마다 정리할 공고를 찾아 요건을 정리한다. AI 와 원문 사이트를 기다리는 동안 다른 예약 작업이 밀리지 않게 전용 스레드에서 돈다.
 */
@Slf4j
@Component
public class RequirementJob {

    // 한 회차에 해 보는 공고 수. 건너뛴 공고는 세지 않는다.
    private static final int BATCH = 20;

    private final JobPostingRepository jobPostingRepository;
    private final RequirementOrganizer organizer;
    private final ExecutorService executor = Executors.newSingleThreadExecutor(
            Thread.ofPlatform().name("requirement").factory());
    private final AtomicBoolean running = new AtomicBoolean();

    public RequirementJob(JobPostingRepository jobPostingRepository, RequirementOrganizer organizer) {
        this.jobPostingRepository = jobPostingRepository;
        this.organizer = organizer;
    }

    @Scheduled(initialDelay = 1, fixedDelay = 10, timeUnit = TimeUnit.MINUTES)
    void start() {
        if (running.compareAndSet(false, true)) {
            executor.execute(() -> {
                try {
                    runRound();
                } catch (RuntimeException e) {
                    log.warn("요건 정리 회차 실패: {}", e.getClass().getName());
                } finally {
                    running.set(false);
                }
            });
        }
    }

    void runRound() {
        int attempted = 0;
        for (Long postingId : jobPostingRepository.findRequirementTargetIds()) {
            if (attempted >= BATCH || Thread.currentThread().isInterrupted()) {
                return;
            }
            Outcome outcome;
            try {
                outcome = organizer.organize(postingId);
            } catch (RuntimeException e) {
                // 예외 메시지에는 본문 조각이 섞일 수 있어 종류만 남긴다.
                log.warn(
                        "요건을 정리하지 못함 postingId={} error={}",
                        postingId,
                        e.getClass().getName());
                outcome = Outcome.FAILED;
            }
            if (outcome == Outcome.STOP) {
                return;
            }
            if (outcome != Outcome.SKIPPED) {
                attempted++;
            }
        }
    }

    @PreDestroy
    void shutdown() {
        executor.shutdownNow();
    }
}
