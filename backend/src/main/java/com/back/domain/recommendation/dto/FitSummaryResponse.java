package com.back.domain.recommendation.dto;

import com.back.domain.document.entity.DocType;
import com.back.domain.posting.dto.PostingSummaryResponse.FitLevel;
import com.back.domain.recommendation.service.ScoreCalculator.Checks;
import java.time.OffsetDateTime;
import java.util.List;

/**
 * 맞춤 요약 (API 명세 4-1). 점수 숫자는 주지 않는다.
 *
 * @param fitLevel 비교할 필수 요건이 모자라 점수가 없으면 null
 * @param calculatedAt 점수가 없으면 null
 */
public record FitSummaryResponse(
        boolean isRecommended,
        String reason,
        FitLevel fitLevel,
        Required required,
        Preferred preferred,
        Talent talent,
        OffsetDateTime calculatedAt) {

    /**
     * 필수 요건.
     *
     * @param totalCount 비교할 기준이 있는 필수 요건 수
     * @param uncountedItems 비교할 기준이 없는 필수 요건
     */
    public record Required(long matchedCount, int totalCount, List<Item> items, List<UncountedItem> uncountedItems) {}

    /** foundIn 은 못 찾았거나 커리어 프로필에서만 맞았으면 null */
    public record Item(Long requirementId, String content, boolean matched, DocType foundIn, Checks checks) {}

    public record UncountedItem(Long requirementId, String content) {}

    public record Preferred(List<PreferredItem> matchedItems) {}

    public record PreferredItem(Long requirementId, String content, DocType foundIn) {}

    public record Talent(List<Tag> matchedTags) {}

    public record Tag(Long id, String name, DocType foundIn) {}

    /** 점수가 아직 없거나 낡아서 계산을 시작했을 때의 본문. */
    public record Calculating(String status) {}
}
