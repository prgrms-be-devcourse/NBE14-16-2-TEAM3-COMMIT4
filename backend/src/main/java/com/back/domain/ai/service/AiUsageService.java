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
import java.time.Duration;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.util.EnumMap;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** 오늘 AI 를 몇 번 썼는지 세고, 더 불러도 되는지 확인한다. 하루는 한국 시간 0시에 바뀐다. */
@Slf4j
@Service
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class AiUsageService {

    private final AiCallLogRepository aiCallLogRepository;
    private final UserRepository userRepository;
    private final AiProperties properties;
    private final Clock clock;
    private final StringRedisTemplate redis;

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
        if (needsCheck(callType, userId)) {
            requireConsent(userId);
            requireRemaining(callType, userId, 1, 1);
        }
    }

    /** 부르는 동안 잡아 두는 자리. 호출 기록을 남긴 뒤 {@link #release()} 한다. */
    public interface Slot {
        void release();
    }

    /**
     * 부르기 전에 자리를 잡는다. 기록은 호출이 끝난 뒤에야 남으므로, 진행 중인 호출까지 세어야 겹쳐 불러도 횟수를 넘지 않는다. 겹치면
     * 넘치게 통과시키지 않고 거절하는 쪽으로 틀린다.
     *
     * <p>진행 중인 자리를 읽은 다음에 DB 를 세어야 막 끝난 호출을 빠뜨리지 않는다. 그래서 DB 조회를 한 트랜잭션으로 묶지 않는다.
     *
     * @throws BusinessException {@link #checkAvailable} 과 같다
     */
    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    public Slot reserve(AiCallType callType, Long userId) {
        if (!needsCheck(callType, userId)) {
            return () -> {};
        }
        requireConsent(userId);
        String key = "ai:inflight:" + userId;
        String member = callType + ":" + UUID.randomUUID();
        // 서버가 죽어 풀지 못한 자리는 AI 를 기다리는 시간이 지나면 버린다.
        Duration lifetime = properties.timeout().plusMinutes(1);
        // 점수는 만료 시각(밀리초)이다. double 로 바꿔도 이 크기의 정수는 그대로다.
        double now = clock.millis();
        redis.opsForZSet().removeRangeByScore(key, 0, now);
        redis.opsForZSet().add(key, member, now + lifetime.toMillis());
        redis.expire(key, lifetime);
        Slot slot = () -> release(key, member);
        try {
            Set<String> inFlight = redis.opsForZSet().range(key, 0, -1);
            long sameType = inFlight.stream()
                    .filter(other -> other.startsWith(callType + ":"))
                    .count();
            requireRemaining(callType, userId, sameType, inFlight.size());
        } catch (RuntimeException e) {
            slot.release();
            throw e;
        }
        return slot;
    }

    // 풀지 못해도 이미 얻은 결과나 실패 까닭을 바꾸지 않는다. 자리는 시간이 지나면 버려진다.
    private void release(String key, String member) {
        try {
            redis.opsForZSet().remove(key, member);
        } catch (RuntimeException e) {
            log.warn("AI 호출 자리를 풀지 못함: {}", e.getClass().getName());
        }
    }

    // 요건 정리는 사용자의 횟수와 상한에 넣지 않는다. 공고만 보내므로 동의도 필요 없다.
    private static boolean needsCheck(AiCallType callType, Long userId) {
        return userId != null && callType != AiCallType.REQUIREMENT;
    }

    // 사용자의 문서가 밖으로 나간다.
    private void requireConsent(long userId) {
        if (!hasConsented(userId)) {
            throw new BusinessException(ErrorCode.AI_CONSENT_REQUIRED);
        }
    }

    /**
     * @param sameType 이번 호출을 넣어, 같은 종류로 나가는 호출 수
     * @param all 이번 호출을 넣어, 나가는 호출 수
     */
    private void requireRemaining(AiCallType callType, long userId, long sameType, long all) {
        LocalDate today = LocalDate.now(clock);
        Integer limit = properties.dailyLimits().get(callType);
        if (limit != null && countUsed(userId, callType, today) + sameType > limit) {
            throw new BusinessException(
                    ErrorCode.DAILY_LIMIT_EXCEEDED, Map.of("usageType", callType, "resetAt", resetAt(today)));
        }

        Integer cap = properties.dailyCallCap();
        if (cap != null
                && aiCallLogRepository.countByUserIdAndCallTypeNotAndStartedAtGreaterThanEqual(
                                        userId, AiCallType.REQUIREMENT, today.atStartOfDay())
                                + all
                        > cap) {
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
