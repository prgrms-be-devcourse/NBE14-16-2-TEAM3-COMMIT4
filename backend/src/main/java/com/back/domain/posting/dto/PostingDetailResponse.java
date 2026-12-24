package com.back.domain.posting.dto;

import com.back.domain.posting.entity.JobPosting;
import com.back.domain.posting.entity.RequirementStatus;
import com.fasterxml.jackson.annotation.JsonUnwrapped;
import java.time.OffsetDateTime;
import java.time.ZoneId;

/** 공고 상세. 요약의 모든 칸에 본문과 요건을 더한다. */
public record PostingDetailResponse(
        @JsonUnwrapped PostingSummaryResponse summary,
        String sourceUrl,
        String description,
        RequirementStatus requirementStatus,
        OffsetDateTime updatedAt) {

    public static PostingDetailResponse of(JobPosting posting, PostingSummaryResponse summary) {
        return new PostingDetailResponse(
                summary,
                posting.getSourceUrl(),
                posting.getDescription(),
                posting.getRequirementStatus(),
                posting.getUpdatedAt().atZone(ZoneId.systemDefault()).toOffsetDateTime());
    }
}
