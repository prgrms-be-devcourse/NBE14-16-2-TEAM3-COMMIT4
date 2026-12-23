package com.back.domain.posting.dto;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.Size;

/** 공고 목록의 검색 조건 (API 명세 2-1). */
public record PostingSearchRequest(
        @Size(max = 100) String query,
        String cursor,
        @Min(1) @Max(50) Integer size) {

    public PostingSearchRequest {
        size = size == null ? 20 : size;
    }
}
