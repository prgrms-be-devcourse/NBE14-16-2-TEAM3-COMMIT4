package com.back.domain.recommendation.service;

import com.back.domain.document.entity.DocType;
import com.back.domain.posting.entity.MatchMode;
import com.back.domain.posting.entity.RequirementKind;
import com.back.domain.recommendation.RecommendationProperties;
import com.back.domain.reference.entity.Education;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/** 공고 요건과 회원 정보로 추천 점수를 낸다. DB 를 보지 않는다. */
@Component
@RequiredArgsConstructor
public class ScoreCalculator {

    private final RecommendationProperties properties;

    /** 요건 한 줄. */
    public record Requirement(
            Long id,
            RequirementKind kind,
            Long talentTagId,
            MatchMode matchMode,
            Integer minCareerYears,
            Education minEducation,
            List<RequiredSkill> skills) {}

    public record RequiredSkill(Long skillId, String gradeGroup, Integer gradeRank, Integer minScore) {}

    public record Match(Long requirementId, boolean matched, DocType foundIn) {}

    public record Score(
            BigDecimal required,
            BigDecimal preferred,
            BigDecimal talent,
            BigDecimal total,
            boolean recommended,
            List<Match> matches) {}

    /** 비교할 필수 요건이 모자라면 빈 값. */
    public Optional<Score> calculate(UserFacts user, List<Requirement> requirements) {
        List<Match> matches = new ArrayList<>();
        for (Requirement requirement : requirements) {
            if (hasCriteria(requirement)) {
                matches.add(new Match(requirement.id(), satisfiesSkills(user, requirement), null));
            }
        }
        if (matches.size() < properties.minRequiredCount()) {
            return Optional.empty();
        }
        long matched = matches.stream().filter(Match::matched).count();
        BigDecimal required = part(properties.requiredWeight(), matched, matches.size());
        boolean recommended = required.compareTo(BigDecimal.valueOf(properties.recommendScore())) >= 0;
        return Optional.of(new Score(required, BigDecimal.ZERO, BigDecimal.ZERO, required, recommended, matches));
    }

    private static boolean hasCriteria(Requirement requirement) {
        return !requirement.skills().isEmpty()
                || requirement.minCareerYears() != null
                || requirement.minEducation() != null;
    }

    private static boolean satisfiesSkills(UserFacts user, Requirement requirement) {
        return requirement.skills().stream()
                .anyMatch(required -> user.skills().stream()
                        .anyMatch(mine -> mine.skillId().equals(required.skillId())));
    }

    private static BigDecimal part(int weight, long matched, int counted) {
        return BigDecimal.valueOf(weight * matched).divide(BigDecimal.valueOf(counted), 2, RoundingMode.HALF_UP);
    }
}
