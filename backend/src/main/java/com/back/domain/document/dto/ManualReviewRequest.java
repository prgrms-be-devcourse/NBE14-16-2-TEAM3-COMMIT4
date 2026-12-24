package com.back.domain.document.dto;

import com.back.domain.career.dto.CareerProfileSaveRequest.SkillScore;
import com.back.domain.document.entity.ReviewMethod;
import com.back.domain.reference.entity.Education;
import com.back.domain.reference.entity.JobCategory;
import jakarta.validation.Valid;
import jakarta.validation.constraints.AssertTrue;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.math.BigDecimal;
import java.util.List;

/**
 * 문서 검토 시작 요청 가운데 직접 쓰기 (명세 3-12). 쓸 것이 없는 칸은 null 이나 빈 목록으로 보낸다.
 *
 * <p>목록이 아예 없으면 거절하고, 연차를 BigDecimal 로 받는 까닭은 {@code CareerProfileSaveRequest} 와 같다.
 */
public record ManualReviewRequest(
        @NotNull(message = "검토 방법이 필요해요.") ReviewMethod method,
        @NotNull(message = "관심 직무 목록이 필요해요.") List<@NotNull(message = "빈 값을 넣을 수 없어요.") JobCategory> jobCategories,

        @Min(value = 0, message = "연차는 0부터 60까지 넣을 수 있어요.")
        @Max(value = 60, message = "연차는 0부터 60까지 넣을 수 있어요.")
        @Digits(integer = 9, fraction = 0, message = "연차는 정수로 넣어 주세요.")
        BigDecimal careerYears,

        Education education,
        @NotNull(message = "선호 지역 목록이 필요해요.") List<@NotNull(message = "빈 값을 넣을 수 없어요.") Long> regionIds,
        @NotNull(message = "스킬 목록이 필요해요.") List<@NotNull(message = "빈 값을 넣을 수 없어요.") @Valid SkillScore> skills,
        @NotNull(message = "인재상 꼬리표 목록이 필요해요.") List<@NotNull(message = "빈 값을 넣을 수 없어요.") Long> talentTagIds,

        @NotNull(message = "경험 목록이 필요해요.")
        @Size(max = ReviewUpdateRequest.MAX_EXPERIENCES, message = "경험은 100개까지 넣을 수 있어요.")
        List<
                        @NotBlank(message = "빈 경험을 넣을 수 없어요.")
                        @Size(max = ReviewUpdateRequest.MAX_EXPERIENCE_LENGTH, message = "경험 하나가 너무 길어요.") String>
                experiences) {

    /** AI 검토는 CM4-10 의 다음 PR 에서 붙인다. 그 전에는 받은 척하지 않고 거절한다. */
    @AssertTrue(message = "지금은 직접 쓰기(MANUAL)만 할 수 있어요.")
    boolean isManual() {
        return method != ReviewMethod.AI;
    }
}
