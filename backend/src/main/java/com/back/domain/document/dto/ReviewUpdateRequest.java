package com.back.domain.document.dto;

import com.back.domain.career.dto.CareerProfileSaveRequest.SkillScore;
import com.back.domain.reference.entity.Education;
import com.back.domain.reference.entity.JobCategory;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.math.BigDecimal;
import java.util.List;

/** 검토 결과 고치기 요청 (명세 3-14). 전체를 보낸다. 빠진 항목은 지워진다. */
public record ReviewUpdateRequest(
        @NotNull(message = "관심 직무 목록이 필요해요.") List<@NotNull(message = "빈 값을 넣을 수 없어요.") JobCategory> jobCategories,

        @Min(value = 0, message = "연차는 0부터 60까지 넣을 수 있어요.")
        @Max(value = 60, message = "연차는 0부터 60까지 넣을 수 있어요.")
        @Digits(integer = 9, fraction = 0, message = "연차는 정수로 넣어 주세요.")
        BigDecimal careerYears,

        Education education,
        @NotNull(message = "선호 지역 목록이 필요해요.") List<@NotNull(message = "빈 값을 넣을 수 없어요.") Long> regionIds,
        @NotNull(message = "스킬 목록이 필요해요.") List<@NotNull(message = "빈 값을 넣을 수 없어요.") @Valid SkillScore> skills,
        @NotNull(message = "인재상 꼬리표 목록이 필요해요.") List<@NotNull(message = "빈 값을 넣을 수 없어요.") Long> talentTagIds,

        @NotNull(message = "경험 목록이 필요해요.") @Size(max = MAX_EXPERIENCES, message = "경험은 100개까지 넣을 수 있어요.")
        List<@NotNull(message = "빈 값을 넣을 수 없어요.") @Valid ExperienceItem> experiences) {

    public static final int MAX_EXPERIENCES = 100;

    /** DB 칸(TEXT, 65,535바이트)에 한글로 채워도 들어가는 길이. 넘으면 저장하다 500 이 난다. */
    public static final int MAX_EXPERIENCE_LENGTH = 20_000;

    /**
     * 경험 하나.
     *
     * @param id 이미 있는 경험. null 이면 새 경험이다
     */
    public record ExperienceItem(
            Long id,

            @NotBlank(message = "빈 경험을 넣을 수 없어요.") @Size(max = MAX_EXPERIENCE_LENGTH, message = "경험 하나가 너무 길어요.")
            String content) {}
}
