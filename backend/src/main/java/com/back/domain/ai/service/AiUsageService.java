package com.back.domain.ai.service;

import com.back.domain.ai.config.AiProperties;
import com.back.domain.ai.dto.AiUsage;
import com.back.domain.ai.entity.AiCallLog;
import com.back.domain.ai.entity.AiCallType;
import com.back.domain.ai.repository.AiCallLogRepository;
import com.back.domain.user.entity.User;
import com.back.domain.user.repository.UserRepository;
import com.back.global.exception.BusinessException;
import com.back.global.exception.ErrorCode;
import java.time.Clock;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.util.EnumMap;
import java.util.Map;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** 오늘 AI 를 몇 번 썼는지 세고, 더 불러도 되는지 확인한다. 하루는 한국 시간 0시에 바뀐다. */
@Service
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class AiUsageService {

    private final AiCallLogRepository aiCallLogRepository;
    private final UserRepository userRepository;
    private final AiProperties properties;
    private final Clock clock;

    /** 한도가 있는 종류마다 오늘 쓴 횟수와 남은 횟수. */
    public Map<AiCallType, AiUsage> today(long userId) {
        Map<AiCallType, AiUsage> usages = new EnumMap<>(AiCallType.class);
        LocalDate today = LocalDate.now(clock);
        properties
                .dailyLimits()
                .forEach((callType, limit) -> usages.put(
                        callType, AiUsage.of(callType, limit, countUsed(userId, callType, today), resetAt(today))));
        return usages;
    }

    /**
     * 지금 AI 를 불러도 되는지 확인한다. 시작 API 가 202 를 주기 전에 먼저 부를 수 있다.
     *
     * @param userId 수집한 공고의 요건 정리는 null. 사용자가 없으므로 확인할 것이 없다
     * @throws BusinessException AI_FEATURE_PAUSED, AI_CONSENT_REQUIRED, DAILY_LIMIT_EXCEEDED, DAILY_AI_CALL_LIMIT_EXCEEDED
     */
    public void checkAvailable(AiCallType callType, Long userId) {
        checkAvailable(callType, userId, false);
    }

    /**
     * {@link #checkAvailable(AiCallType, Long)} 과 같지만, {@code skipDailyLimit} 이 참이면 종류별 하루 한도를 보지 않는다.
     *
     * @param skipDailyLimit {@link AiCallRequest#skipDailyLimit()} 과 같은 값
     */
    public void checkAvailable(AiCallType callType, Long userId, boolean skipDailyLimit) {
        if (needsCheck(callType, userId)) {
            requireAvailable(callType, userRepository.findById(userId), skipDailyLimit);
        }
    }

    /**
     * {@link #checkAvailable} 과 같지만 사용자 행을 잠근다. 부르기 전 기록을 남기는 트랜잭션의 첫 조회로 불러야, 겹쳐 온 요청이 앞 요청의
     * 기록까지 센다.
     */
    @Transactional
    public void checkAvailableWithLock(AiCallType callType, Long userId, boolean skipDailyLimit) {
        if (needsCheck(callType, userId)) {
            requireAvailable(callType, userRepository.findWithLockById(userId), skipDailyLimit);
        }
    }

    // 요건 정리는 사용자의 횟수와 상한에 넣지 않는다. 공고만 보내므로 동의도 필요 없다.
    private static boolean needsCheck(AiCallType callType, Long userId) {
        return userId != null && callType != AiCallType.REQUIREMENT;
    }

    private void requireAvailable(AiCallType callType, Optional<User> found, boolean skipDailyLimit) {
        // 막아 둔 기능에 동의부터 받지 않도록 동의보다 먼저 본다.
        if (!properties.memberDocumentsEnabled()) {
            throw new BusinessException(ErrorCode.AI_FEATURE_PAUSED);
        }
        // 사용자의 문서가 밖으로 나간다.
        User user = found.filter(candidate -> candidate.getAiConsentAt() != null)
                .orElseThrow(() -> new BusinessException(ErrorCode.AI_CONSENT_REQUIRED));
        long userId = user.getId();
        LocalDateTime now = LocalDateTime.now(clock);
        LocalDate today = now.toLocalDate();
        Integer limit = skipDailyLimit ? null : properties.dailyLimits().get(callType);
        // 서버가 죽어 끝을 적지 못한 줄은 AI 를 기다리는 시간이 지나면 종류별 횟수에서 뺀다. 전체 상한에는 남는다.
        LocalDateTime alive = now.minus(properties.timeout().plusMinutes(1));
        if (limit != null
                && aiCallLogRepository.countUsedOrInProgress(
                                userId, callType, today.atStartOfDay(), alive, AiCallLog.IN_PROGRESS)
                        >= limit) {
            throw new BusinessException(
                    ErrorCode.DAILY_LIMIT_EXCEEDED, Map.of("usageType", callType, "resetAt", resetAt(today)));
        }

        Integer cap = properties.dailyCallCap();
        if (cap != null
                && aiCallLogRepository.countByUserIdAndCallTypeNotAndStartedAtGreaterThanEqual(
                                userId, AiCallType.REQUIREMENT, today.atStartOfDay())
                        >= cap) {
            throw new BusinessException(ErrorCode.DAILY_AI_CALL_LIMIT_EXCEEDED, Map.of("resetAt", resetAt(today)));
        }
    }

    private long countUsed(long userId, AiCallType callType, LocalDate today) {
        LocalDateTime midnight = today.atStartOfDay();
        return aiCallLogRepository.countByUserIdAndCallTypeAndCountedTrueAndStartedAtGreaterThanEqual(
                userId, callType, midnight);
    }

    private OffsetDateTime resetAt(LocalDate today) {
        return today.plusDays(1).atStartOfDay(clock.getZone()).toOffsetDateTime();
    }
}
