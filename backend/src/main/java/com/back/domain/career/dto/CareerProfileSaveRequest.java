package com.back.domain.career.dto;

import com.back.domain.reference.entity.CompanySize;
import com.back.domain.reference.entity.Education;
import com.back.domain.reference.entity.JobCategory;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.PositiveOrZero;
import java.math.BigDecimal;
import java.util.List;

/**
 * 커리어 프로필 저장 요청 (명세 0-E). 전체를 보낸다.
 *
 * <p>목록이 아예 없으면 거절한다. 빈 목록으로 보면 저장된 값이 모르는 사이에 지워진다.
 *
 * <p>연차와 점수는 BigDecimal 로 받는다. Integer 로 받으면 검사하기 전에 소수가 잘려서 990.9 가 990 으로 저장된다.
 *
 * @param companySizes 비어 있으면 전체로 본다.
 * @param regionIds 비어 있으면 전체로 본다.
 */
public record CareerProfileSaveRequest(
        @NotNull(message = "관심 직무 목록이 필요해요.") List<@NotNull(message = "빈 값을 넣을 수 없어요.") JobCategory> jobCategories,

        @Min(value = 0, message = "연차는 0부터 60까지 넣을 수 있어요.")
        @Max(value = 60, message = "연차는 0부터 60까지 넣을 수 있어요.")
        @Digits(integer = 9, fraction = 0, message = "연차는 정수로 넣어 주세요.")
        BigDecimal careerYears,

        Education education,
        @NotNull(message = "스킬 목록이 필요해요.") List<@NotNull(message = "빈 값을 넣을 수 없어요.") @Valid SkillScore> skills,
        @NotNull(message = "기업 선호 목록이 필요해요.") List<@NotNull(message = "빈 값을 넣을 수 없어요.") CompanySize> companySizes,
        @NotNull(message = "선호 지역 목록이 필요해요.") List<@NotNull(message = "빈 값을 넣을 수 없어요.") Long> regionIds) {

    /**
     * 고른 스킬 하나.
     *
     * @param score 내 점수. 없으면 점수 없이 저장한다. 만점을 넘는지는 스킬을 읽은 뒤 서비스에서 본다.
     */
    public record SkillScore(
            @NotNull(message = "스킬 id가 필요해요.") Long id,

            @PositiveOrZero(message = "점수는 0점부터 넣을 수 있어요.")
            @Digits(integer = 9, fraction = 0, message = "점수는 정수로 넣어 주세요.")
            BigDecimal score) {}
}
