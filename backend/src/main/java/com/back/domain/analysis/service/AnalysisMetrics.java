package com.back.domain.analysis.service;

import com.back.global.exception.ErrorCode;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import java.util.Arrays;
import java.util.EnumMap;
import java.util.Map;
import org.springframework.stereotype.Component;

/** AI 를 부르지 않아 호출 기록에 없는 숫자. 이름표는 정해진 코드 값뿐이고, 아직 없어도 0 으로 보이게 켤 때 만든다. */
@Component
class AnalysisMetrics {

    private static final Map<ErrorCode, String> BLOCKED_REASONS = Map.of(
            ErrorCode.DAILY_LIMIT_EXCEEDED, "DAILY_LIMIT",
            ErrorCode.DAILY_AI_CALL_LIMIT_EXCEEDED, "DAILY_CALL_CAP",
            ErrorCode.ANALYSIS_IN_PROGRESS, "IN_PROGRESS");

    private final Counter reused;
    private final Map<UnavailableReason, Counter> unavailable = new EnumMap<>(UnavailableReason.class);
    private final Map<ErrorCode, Counter> blocked = new EnumMap<>(ErrorCode.class);

    AnalysisMetrics(MeterRegistry registry) {
        reused = registry.counter("ai.analysis.reused");
        Arrays.stream(UnavailableReason.values())
                .forEach(reason ->
                        unavailable.put(reason, registry.counter("ai.analysis.unavailable", "reason", reason.name())));
        BLOCKED_REASONS.forEach(
                (code, reason) -> blocked.put(code, registry.counter("ai.analysis.blocked", "reason", reason)));
    }

    void reused() {
        reused.increment();
    }

    void unavailable(UnavailableReason reason) {
        unavailable.get(reason).increment();
    }

    /** 횟수나 상한, 진행 중이라 막힌 것만 센다. 다른 까닭은 세지 않는다. */
    void blocked(ErrorCode code) {
        Counter counter = blocked.get(code);
        if (counter != null) {
            counter.increment();
        }
    }
}
