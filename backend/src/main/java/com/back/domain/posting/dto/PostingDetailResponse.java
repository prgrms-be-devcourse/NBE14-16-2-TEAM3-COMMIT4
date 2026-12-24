package com.back.domain.posting.dto;

import com.back.domain.posting.entity.JobPosting;
import com.back.domain.posting.entity.PostingRequirement;
import com.back.domain.posting.entity.RequirementKind;
import com.back.domain.posting.entity.RequirementStatus;
import com.back.domain.reference.dto.ReferenceResponse;
import com.fasterxml.jackson.annotation.JsonUnwrapped;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.util.List;

/** 공고 상세. 요약의 모든 칸에 본문과 요건을 더한다. */
public record PostingDetailResponse(
        @JsonUnwrapped PostingSummaryResponse summary,
        String sourceUrl,
        String description,
        RequirementStatus requirementStatus,
        Requirements requirements,
        OffsetDateTime updatedAt) {

    public static PostingDetailResponse of(
            JobPosting posting, PostingSummaryResponse summary, List<PostingRequirement> requirements) {
        return new PostingDetailResponse(
                summary,
                posting.getSourceUrl(),
                posting.getDescription(),
                posting.getRequirementStatus(),
                Requirements.of(requirements),
                posting.getUpdatedAt().atZone(ZoneId.systemDefault()).toOffsetDateTime());
    }

    /** 종류별 요건. 없는 종류는 빈 목록이다. */
    public record Requirements(List<Requirement> required, List<Requirement> preferred, List<Talent> talent) {

        static Requirements of(List<PostingRequirement> requirements) {
            return new Requirements(
                    ofKind(requirements, RequirementKind.REQUIRED),
                    ofKind(requirements, RequirementKind.PREFERRED),
                    requirements.stream()
                            .filter(requirement -> requirement.getKind() == RequirementKind.TALENT)
                            .map(Talent::from)
                            .toList());
        }

        private static List<Requirement> ofKind(List<PostingRequirement> requirements, RequirementKind kind) {
            return requirements.stream()
                    .filter(requirement -> requirement.getKind() == kind)
                    .map(requirement -> new Requirement(requirement.getId(), requirement.getContent()))
                    .toList();
        }
    }

    public record Requirement(Long id, String content) {}

    public record Talent(Long id, String content, ReferenceResponse talentTag) {

        static Talent from(PostingRequirement requirement) {
            return new Talent(
                    requirement.getId(),
                    requirement.getContent(),
                    requirement.getTalentTag() == null ? null : ReferenceResponse.from(requirement.getTalentTag()));
        }
    }
}
