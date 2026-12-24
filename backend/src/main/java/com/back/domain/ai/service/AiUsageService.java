package com.back.domain.ai.service;

import com.back.domain.ai.config.AiProperties;
import com.back.domain.ai.dto.AiUsage;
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
     * @throws BusinessException AI_CONSENT_REQUIRED, DAILY_LIMIT_EXCEEDED, DAILY_AI_CALL_LIMIT_EXCEEDED
     */
    public void checkAvailable(AiCallType callType, Long userId) {
        if (userId == null) {
            return;
        }
        // 공고만 보내는 요건 정리가 아니면 사용자의 문서가 밖으로 나간다.
        if (callType != AiCallType.REQUIREMENT && !hasConsented(userId)) {
            throw new BusinessException(ErrorCode.AI_CONSENT_REQUIRED);
        }

        LocalDate today = LocalDate.now(clock);
        Integer limit = properties.dailyLimits().get(callType);
        if (limit != null && countUsed(userId, callType, today) >= limit) {
            throw new BusinessException(
                    ErrorCode.DAILY_LIMIT_EXCEEDED, Map.of("usageType", callType, "resetAt", resetAt(today)));
        }

        Integer cap = properties.dailyCallCap();
        if (cap != null
                && aiCallLogRepository.countByUserIdAndStartedAtGreaterThanEqual(userId, today.atStartOfDay()) >= cap) {
            throw new BusinessException(ErrorCode.DAILY_AI_CALL_LIMIT_EXCEEDED, Map.of("resetAt", resetAt(today)));
        }
    }

    private boolean hasConsented(long userId) {
        return userRepository.findById(userId).map(User::getAiConsentAt).isPresent();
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
