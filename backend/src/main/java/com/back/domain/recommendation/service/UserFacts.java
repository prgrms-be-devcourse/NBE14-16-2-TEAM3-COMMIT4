package com.back.domain.recommendation.service;

import com.back.domain.career.entity.CareerProfile;
import com.back.domain.document.entity.DocType;
import com.back.domain.document.entity.NormalizedDocument;
import com.back.domain.reference.entity.Education;
import com.back.domain.reference.entity.Skill;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * 점수를 낼 때 보는 회원 정보. 커리어 프로필과 베이스 문서 검토 결과를 합친 것이다.
 *
 * @param skills 출처마다 한 줄. 같은 스킬이 여러 줄일 수 있다
 * @param careerYears 모르면 null
 * @param careerYearsFrom 연차를 가져온 문서. 프로필 값이거나 모르면 null
 * @param education 모르면 null
 * @param educationFrom 학력을 가져온 문서. 프로필 값이거나 모르면 null
 * @param talentTags 꼬리표 id 와 그것이 처음 나온 베이스 문서
 */
public record UserFacts(
        List<UserSkill> skills,
        Integer careerYears,
        DocType careerYearsFrom,
        Education education,
        DocType educationFrom,
        Map<Long, DocType> talentTags) {

    /**
     * 가진 스킬 하나.
     *
     * @param source 베이스 문서 종류. 커리어 프로필의 스킬이면 null
     */
    public record UserSkill(Long skillId, String gradeGroup, Integer gradeRank, Integer score, DocType source) {}

    /**
     * 프로필과 베이스 문서의 검토 결과를 합친다. 연차와 학력은 프로필이 비었을 때만 베이스 이력서의 값을 쓴다.
     *
     * @param bases 베이스 문서 종류별 검토 결과
     */
    static UserFacts of(CareerProfile profile, Map<DocType, NormalizedDocument> bases) {
        List<UserSkill> skills = new ArrayList<>();
        profile.getSkills().forEach(item -> skills.add(skill(item.getSkill(), item.getScore(), null)));
        Map<Long, DocType> talentTags = new HashMap<>();
        // EnumMap 이면 이력서, 포트폴리오, 자기소개서 순서다
        new EnumMap<>(bases).forEach((docType, review) -> {
            review.getSkills().forEach(item -> skills.add(skill(item.getSkill(), item.getScore(), docType)));
            review.getTalentTags()
                    .forEach(item -> talentTags.putIfAbsent(item.getTalentTag().getId(), docType));
        });

        NormalizedDocument resume = bases.get(DocType.RESUME);
        boolean yearsFromResume = profile.getCareerYears() == null && resume.getCareerYears() != null;
        boolean educationFromResume = profile.getEducation() == null && resume.getEducation() != null;
        return new UserFacts(
                skills,
                yearsFromResume ? resume.getCareerYears() : profile.getCareerYears(),
                yearsFromResume ? DocType.RESUME : null,
                educationFromResume ? resume.getEducation() : profile.getEducation(),
                educationFromResume ? DocType.RESUME : null,
                talentTags);
    }

    private static UserSkill skill(Skill skill, Integer score, DocType source) {
        return new UserSkill(skill.getId(), skill.getGradeGroup(), skill.getGradeRank(), score, source);
    }
}
