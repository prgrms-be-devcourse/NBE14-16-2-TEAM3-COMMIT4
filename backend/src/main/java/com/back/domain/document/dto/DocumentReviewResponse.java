package com.back.domain.document.dto;

import com.back.domain.document.entity.DocType;
import com.back.domain.document.entity.DocumentVersion;
import com.back.domain.document.entity.ItemOrigin;
import com.back.domain.document.entity.NormalizedDocument;
import com.back.domain.document.entity.ReviewMethod;
import com.back.domain.reference.entity.Education;
import com.back.domain.reference.entity.JobCategory;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.Comparator;
import java.util.List;

/**
 * 검토 상태와 결과 (명세 3-13). 보낸 순서는 저장하지 않아서 목록은 id 순으로 준다.
 *
 * @param status 저장된 결과가 있으면 DONE. 진행 중과 실패는 AI 검토와 함께 붙인다
 * @param aiResultVersion 같은 파일을 AI 로 검토한 다른 버전. AI 검토를 붙이기 전이라 지금은 항상 null 이다
 */
public record DocumentReviewResponse(
        Long id,
        Long documentVersionId,
        DocType docType,
        ReviewMethod method,
        String status,
        OffsetDateTime normalizedAt,
        List<JobCategoryItem> jobCategories,
        Integer careerYears,
        Education education,
        List<NamedItem> regions,
        List<SkillItem> skills,
        List<NamedItem> talentTags,
        List<ExperienceItem> experiences,
        boolean isBase,
        AiResultVersion aiResultVersion) {

    public static DocumentReviewResponse of(NormalizedDocument review, boolean isBase) {
        DocumentVersion version = review.getDocumentVersion();
        return new DocumentReviewResponse(
                review.getId(),
                version.getId(),
                version.getDocument().getDocType(),
                review.getMethod(),
                "DONE",
                review.getCreatedAt().atOffset(ZoneOffset.ofHours(9)), // DB 의 시각은 한국 시간이다
                review.getJobCategories().stream()
                        .map(item -> new JobCategoryItem(item.getJobCategory(), item.getOrigin()))
                        .sorted(Comparator.comparing(JobCategoryItem::value))
                        .toList(),
                review.getCareerYears(),
                review.getEducation(),
                review.getRegions().stream()
                        .map(item -> new NamedItem(
                                item.getRegion().getId(), item.getRegion().getName(), item.getOrigin()))
                        .sorted(Comparator.comparing(NamedItem::id))
                        .toList(),
                review.getSkills().stream()
                        .map(item -> new SkillItem(
                                item.getSkill().getId(),
                                item.getSkill().getName(),
                                item.getScore(),
                                item.getSkill().getMaxScore(),
                                item.getOrigin()))
                        .sorted(Comparator.comparing(SkillItem::id))
                        .toList(),
                review.getTalentTags().stream()
                        .map(item -> new NamedItem(
                                item.getTalentTag().getId(), item.getTalentTag().getName(), item.getOrigin()))
                        .sorted(Comparator.comparing(NamedItem::id))
                        .toList(),
                review.getExperiences().stream()
                        .map(item -> new ExperienceItem(item.getId(), item.getContent(), item.getOrigin()))
                        .toList(),
                isBase,
                null);
    }

    public record JobCategoryItem(JobCategory value, ItemOrigin origin) {}

    /** 지역이나 인재상 꼬리표 하나. */
    public record NamedItem(Long id, String name, ItemOrigin origin) {}

    /**
     * 스킬 하나.
     *
     * @param score 시험 점수. 없으면 null
     * @param maxScore 만점. null 이면 점수를 넣을 수 없는 스킬이다
     */
    public record SkillItem(Long id, String name, Integer score, Integer maxScore, ItemOrigin origin) {}

    public record ExperienceItem(Long id, String content, ItemOrigin origin) {}

    public record AiResultVersion(Long id, int versionNo) {}
}
