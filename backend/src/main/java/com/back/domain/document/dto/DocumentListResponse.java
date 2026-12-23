package com.back.domain.document.dto;

import com.back.domain.document.entity.DocType;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;

/**
 * 문서 목록. 최근에 버전을 올린 순이다.
 *
 * @param countsByType 종류별 내 문서 수와 합계(ALL). 종류 필터와 검색의 영향을 받지 않는다.
 * @param totalCount 종류 필터와 검색을 적용한 문서 수
 */
public record DocumentListResponse(
        List<Item> items, Map<String, Long> countsByType, String nextCursor, boolean hasNext, long totalCount) {

    /**
     * 문서 하나.
     *
     * @param isBase 이 문서의 어느 버전이든 베이스면 true
     */
    public record Item(
            Long id,
            DocType docType,
            String name,
            boolean isBase,
            LatestVersion latestVersion,
            long versionCount,
            long attachedApplicationCount) {}

    public record LatestVersion(
            Long id,
            int versionNo,
            String fileName,
            long sizeBytes,
            OffsetDateTime uploadedAt,
            boolean extractFailed) {}
}
