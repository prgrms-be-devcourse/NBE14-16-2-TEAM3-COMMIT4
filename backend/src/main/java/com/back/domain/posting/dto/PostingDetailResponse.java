package com.back.domain.posting.dto;

import com.back.domain.posting.dto.PostingSummaryResponse.MyApplication;
import com.back.domain.posting.entity.JobPosting;
import com.back.domain.posting.entity.MatchMode;
import com.back.domain.posting.entity.PostingRequirement;
import com.back.domain.posting.entity.RequirementKind;
import com.back.domain.posting.entity.RequirementStatus;
import com.back.domain.reference.dto.ReferenceResponse;
import com.back.domain.reference.entity.Education;
import com.fasterxml.jackson.annotation.JsonUnwrapped;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.util.List;
import java.util.Map;

/** 공고 상세. 요약의 모든 칸에 본문과 요건을 더한다. */
public record PostingDetailResponse(
        @JsonUnwrapped PostingSummaryResponse summary,
        String sourceUrl,
        String description,
        RequirementStatus requirementStatus,
        Requirements requirements,
        OffsetDateTime updatedAt) {

    public static PostingDetailResponse of(
            JobPosting posting,
            PostingSummaryResponse summary,
            List<PostingRequirement> requirements,
            Map<Long, List<ReferenceResponse>> requirementSkills) {
        return new PostingDetailResponse(
                summary,
                posting.getSourceUrl(),
                posting.getDescription(),
                posting.getRequirementStatus(),
                Requirements.of(requirements, requirementSkills),
                posting.getUpdatedAt().atZone(ZoneId.systemDefault()).toOffsetDateTime());
    }

    /** 내린 공고. 응답 모양은 같고 {@link PostingSummaryResponse#takenDown}의 값만 남긴다. */
    public static PostingDetailResponse takenDown(JobPosting posting, MyApplication myApplication) {
        return new PostingDetailResponse(
                PostingSummaryResponse.takenDown(posting, myApplication),
                null,
                null,
                null,
                Requirements.of(List.of(), Map.of()),
                null);
    }

    /** 종류별 요건. 없는 종류는 빈 목록이다. */
    public record Requirements(List<Requirement> required, List<Requirement> preferred, List<Talent> talent) {

        static Requirements of(List<PostingRequirement> requirements, Map<Long, List<ReferenceResponse>> skills) {
            return new Requirements(
                    ofKind(requirements, RequirementKind.REQUIRED, skills),
                    ofKind(requirements, RequirementKind.PREFERRED, skills),
                    requirements.stream()
                            .filter(requirement -> requirement.getKind() == RequirementKind.TALENT)
                            .map(Talent::from)
                            .toList());
        }

        private static List<Requirement> ofKind(
                List<PostingRequirement> requirements,
                RequirementKind kind,
                Map<Long, List<ReferenceResponse>> skills) {
            return requirements.stream()
                    .filter(requirement -> requirement.getKind() == kind)
                    .map(requirement -> new Requirement(
                            requirement.getId(),
                            requirement.getContent(),
                            Criteria.of(requirement, skills.getOrDefault(requirement.getId(), List.of()))))
                    .toList();
        }
    }

    public record Requirement(Long id, String content, Criteria criteria) {}

    /** 요건 한 줄의 판정 기준. */
    public record Criteria(
            List<ReferenceResponse> skills, MatchMode matchMode, Integer minCareerYears, Education minEducation) {

        /** 기술, 연차, 학력이 모두 없으면 null 이다. */
        static Criteria of(PostingRequirement requirement, List<ReferenceResponse> skills) {
            if (skills.isEmpty() && requirement.getMinCareerYears() == null && requirement.getMinEducation() == null) {
                return null;
            }
            return new Criteria(
                    skills, requirement.getMatchMode(), requirement.getMinCareerYears(), requirement.getMinEducation());
        }
    }

    public record Talent(Long id, String content, ReferenceResponse talentTag) {

        static Talent from(PostingRequirement requirement) {
            return new Talent(
                    requirement.getId(),
                    requirement.getContent(),
                    requirement.getTalentTag() == null ? null : ReferenceResponse.from(requirement.getTalentTag()));
        }
    }
}
