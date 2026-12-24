package com.back.domain.application.dto;

import com.back.domain.application.entity.ApplicationStatus;
import java.util.List;
import java.util.Map;

/**
 * 지원 목록. 최근에 담은 순이다.
 *
 * @param countsByStatus 상태별 내 지원 수. 상태 필터의 영향을 받지 않는다.
 * @param totalCount 상태 필터를 적용한 지원 수
 */
public record ApplicationListResponse(
        List<ApplicationSummaryResponse> items,
        Map<ApplicationStatus, Long> countsByStatus,
        String nextCursor,
        boolean hasNext,
        long totalCount) {}
