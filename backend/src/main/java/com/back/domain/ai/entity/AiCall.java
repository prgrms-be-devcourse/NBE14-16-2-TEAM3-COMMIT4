package com.back.domain.ai.entity;

import java.time.LocalDateTime;

/**
 * AI 를 한 번 부른 내용. 성공과 실패가 함께 갖는 값이다.
 *
 * @param userId 부른 사용자. 수집한 공고의 요건 정리는 null
 * @param documentVersionId 검토한 문서 버전. 문서 검토가 아니면 null
 * @param postingId 분석하거나 요건을 정리한 공고. 문서 검토면 null
 */
public record AiCall(
        Long userId,
        AiCallType callType,
        Long documentVersionId,
        Long postingId,
        String model,
        LocalDateTime startedAt,
        LocalDateTime finishedAt) {}
