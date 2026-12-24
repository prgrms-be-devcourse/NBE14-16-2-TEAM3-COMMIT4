package com.back.domain.posting.dto;

import com.back.domain.reference.entity.JobCategory;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.Size;
import java.util.List;
import java.util.Objects;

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
        careerRanges = withoutBlanks(careerRanges);
        regionIds = withoutBlanks(regionIds);
        skillIds = withoutBlanks(skillIds);
        jobCategories = withoutBlanks(jobCategories);
        hideClosed = hideClosed == null || hideClosed;
        size = size == null ? 20 : size;
    }

    /** "1," 처럼 빈 항목이 섞이면 null 로 들어오므로 버린다. */
    private static <T> List<T> withoutBlanks(List<T> values) {
        return values == null
                ? List.of()
                : values.stream().filter(Objects::nonNull).toList();
    }
}
