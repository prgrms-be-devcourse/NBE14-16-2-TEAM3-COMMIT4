package com.back.domain.posting.dto;

import com.back.domain.reference.entity.JobCategory;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.Size;
import java.util.List;

/** 공고 목록의 검색 조건 (API 명세 2-1). 비어 있는 조건은 거르지 않는다. */
public record PostingSearchRequest(
        // 앞뒤 빈칸을 뺀 값을 검사한다. 빈 검색어는 null 이라 검색하지 않는다.
        @Size(min = 2, message = "검색어는 두 글자 이상 입력해 주세요.") @Size(max = 100)
        String query,

        PostingView view,
        List<CareerRange> careerRanges,
        List<Long> regionIds,
        List<Long> skillIds,
        List<JobCategory> jobCategories,
        Boolean hideClosed,
        String cursor,
        @Min(1) @Max(50) Integer size) {

    public PostingSearchRequest {
        query = query == null || query.isBlank() ? null : query.strip();
        view = view == null ? PostingView.ALL : view;
        careerRanges = careerRanges == null ? List.of() : List.copyOf(careerRanges);
        regionIds = regionIds == null ? List.of() : List.copyOf(regionIds);
        skillIds = skillIds == null ? List.of() : List.copyOf(skillIds);
        jobCategories = jobCategories == null ? List.of() : List.copyOf(jobCategories);
        hideClosed = hideClosed == null || hideClosed;
        size = size == null ? 20 : size;
    }
}
