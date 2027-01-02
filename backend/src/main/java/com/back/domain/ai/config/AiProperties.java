package com.back.domain.ai.config;

import com.back.domain.ai.entity.AiCallType;
import java.time.Duration;
import java.util.Map;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * AI 호출 설정.
 *
 * @param dailyLimits 종류마다 한 사람이 하루에 쓸 수 있는 횟수. 공고 요건 정리(REQUIREMENT)는 한도가 없어 적지 않는다
 * @param dailyCallCap 한 사람의 문서 검토와 맞춤 분석을 합친 하루 상한. 실패도 세고 요건 정리는 세지 않는다. 비어 있으면 막지 않는다
 * @param timeout AI 의 답을 기다리는 시간
 * @param memberDocumentsEnabled 회원 문서를 AI 에 보내는 기능(맞춤 분석, 문서 검토)을 열지. 공고 요건 정리와는 관계없다
 */
@ConfigurationProperties(prefix = "app.ai")
public record AiProperties(
        Map<AiCallType, Integer> dailyLimits, Integer dailyCallCap, Duration timeout, boolean memberDocumentsEnabled) {

    public AiProperties {
        dailyLimits = dailyLimits == null ? Map.of() : Map.copyOf(dailyLimits);
        for (AiCallType callType : AiCallType.values()) {
            // 새 종류를 더하고 한도를 빠뜨리면 끝없이 쓸 수 있게 되므로 서버를 켤 때 막는다.
            if ((callType == AiCallType.REQUIREMENT) == dailyLimits.containsKey(callType)) {
                throw new IllegalArgumentException("app.ai.daily-limits 는 REQUIREMENT 를 뺀 모든 종류에 있어야 합니다: " + callType);
            }
        }
        if (dailyLimits.values().stream().anyMatch(limit -> limit < 0) || (dailyCallCap != null && dailyCallCap < 0)) {
            throw new IllegalArgumentException("app.ai 의 횟수는 0 이상이어야 합니다.");
        }
        if (timeout == null || !timeout.isPositive()) {
            throw new IllegalArgumentException("app.ai.timeout 은 0 보다 커야 합니다.");
        }
    }
}
