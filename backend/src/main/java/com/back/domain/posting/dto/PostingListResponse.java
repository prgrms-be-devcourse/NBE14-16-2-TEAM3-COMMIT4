package com.back.domain.posting.dto;

import java.util.List;

/** 공고 목록. 공통 목록 모양(명세 0-3)에 totalCount 를 더한다. */
public record PostingListResponse(
        List<PostingSummaryResponse> items, String nextCursor, boolean hasNext, long totalCount) {}
