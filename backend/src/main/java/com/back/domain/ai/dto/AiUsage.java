package com.back.domain.ai.dto;

import com.back.domain.ai.entity.AiCallType;
import java.time.OffsetDateTime;

/**
 * 오늘의 AI 사용 횟수 (API 명세 4-3).
 *
 * @param resetAt 횟수가 다시 차는 시각
 */
public record AiUsage(AiCallType usageType, int limit, long used, long remaining, OffsetDateTime resetAt) {

    public static AiUsage of(AiCallType usageType, int limit, long used, OffsetDateTime resetAt) {
        return new AiUsage(usageType, limit, used, Math.max(0, limit - used), resetAt);
    }
}
