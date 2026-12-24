package com.back.domain.career.dto;

import com.back.domain.career.entity.CareerProfile;
import com.back.domain.career.entity.CareerProfileSkill;
import com.back.domain.reference.dto.ReferenceResponse;
import com.back.domain.reference.entity.CompanySize;
import com.back.domain.reference.entity.Education;
import com.back.domain.reference.entity.JobCategory;
import com.back.domain.reference.entity.Region;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.Comparator;
import java.util.List;

/** 커리어 프로필 (명세 0-D, 0-E). 보낸 순서는 저장하지 않아서 스킬과 지역은 id 순으로 준다. */
public record CareerProfileResponse(
        List<JobCategory> jobCategories,
        Integer careerYears,
        Education education,
        List<CareerSkillResponse> skills,
        List<CompanySize> companySizes,
        List<ReferenceResponse> regions,
        OffsetDateTime updatedAt) {

    /** 아직 프로필이 없을 때. */
    public static CareerProfileResponse empty() {
        return new CareerProfileResponse(List.of(), null, null, List.of(), List.of(), List.of(), null);
    }

    public static CareerProfileResponse from(CareerProfile profile) {
        return new CareerProfileResponse(
                profile.getJobCategories().stream().sorted().toList(),
                profile.getCareerYears(),
                profile.getEducation(),
                profile.getSkills().stream()
                        .map(CareerSkillResponse::from)
                        .sorted(Comparator.comparing(CareerSkillResponse::id))
                        .toList(),
                profile.getCompanySizes().stream().sorted().toList(),
                profile.getRegions().stream()
                        .sorted(Comparator.comparing(Region::getId))
                        .map(ReferenceResponse::from)
                        .toList(),
                // DB 의 시각은 한국 시간이다.
                profile.getUpdatedAt().atOffset(ZoneOffset.ofHours(9)));
    }

    /**
     * 프로필의 스킬 하나.
     *
     * @param score 내 점수. 없으면 null.
     * @param maxScore 만점. null 이면 점수를 넣을 수 없는 스킬이다.
     */
    public record CareerSkillResponse(Long id, String name, Integer score, Integer maxScore) {

        private static CareerSkillResponse from(CareerProfileSkill item) {
            return new CareerSkillResponse(
                    item.getSkill().getId(),
                    item.getSkill().getName(),
                    item.getScore(),
                    item.getSkill().getMaxScore());
        }
    }
}
