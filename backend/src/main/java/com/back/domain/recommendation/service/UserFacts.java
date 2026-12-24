package com.back.domain.recommendation.service;

import com.back.domain.document.entity.DocType;
import com.back.domain.reference.entity.Education;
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
     * @param source 베이스 문서 종류. 커리어 프로필의 스킬이면 null
     */
    public record UserSkill(Long skillId, String gradeGroup, Integer gradeRank, Integer score, DocType source) {}
}
