package com.back.domain.recommendation.service;

import com.back.domain.document.entity.DocType;
import com.back.domain.posting.entity.MatchMode;
import com.back.domain.posting.entity.RequirementKind;
import com.back.domain.recommendation.RecommendationProperties;
import com.back.domain.recommendation.service.UserFacts.UserSkill;
import com.back.domain.reference.entity.Education;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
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

    /** checks 는 인재상이면 null */
    public record Match(Long requirementId, boolean matched, DocType foundIn, Checks checks) {}

    /** 기준마다 충족했는지. 그 요건에 없는 기준은 null. */
    public record Checks(Boolean skills, Boolean careerYears, Boolean education) {

        /** 있는 기준을 모두 충족해야 맞다. */
        boolean allMet() {
            return !Boolean.FALSE.equals(skills)
                    && !Boolean.FALSE.equals(careerYears)
                    && !Boolean.FALSE.equals(education);
        }
    }

    public record Score(
            BigDecimal required,
            BigDecimal preferred,
            BigDecimal talent,
            BigDecimal total,
            boolean recommended,
            List<Match> matches) {}

    /** 비교할 필수 요건이 모자라면 빈 값. */
    public Optional<Score> calculate(UserFacts user, List<Requirement> requirements) {
        List<Match> required = new ArrayList<>();
        List<Match> preferred = new ArrayList<>();
        Set<Long> tags = new HashSet<>();
        List<Match> matches = new ArrayList<>();
        for (Requirement requirement : requirements) {
            Match match = judge(user, requirement).orElse(null);
            if (match == null) {
                continue;
            }
            matches.add(match);
            switch (requirement.kind()) {
                case REQUIRED -> required.add(match);
                case PREFERRED -> preferred.add(match);
                case TALENT -> tags.add(requirement.talentTagId());
            }
        }
        if (required.size() < properties.minRequiredCount()) {
            return Optional.empty();
        }
        BigDecimal requiredScore = part(properties.requiredWeight(), matched(required), required.size());
        BigDecimal preferredScore = part(properties.preferredWeight(), matched(preferred), preferred.size());
        BigDecimal talentScore = part(
                properties.talentWeight(),
                tags.stream().filter(user.talentTags()::containsKey).count(),
                tags.size());
        // 비교할 항목이 있는 배점만으로 100 점에 맞춘다. 항목 점수는 환산 전 값 그대로 둔다
        int weights = properties.requiredWeight()
                + (preferred.isEmpty() ? 0 : properties.preferredWeight())
                + (tags.isEmpty() ? 0 : properties.talentWeight());
        BigDecimal total = requiredScore
                .add(preferredScore)
                .add(talentScore)
                .multiply(BigDecimal.valueOf(100))
                .divide(BigDecimal.valueOf(weights), 2, RoundingMode.HALF_UP);
        boolean recommended = total.compareTo(BigDecimal.valueOf(properties.recommendScore())) >= 0;
        return Optional.of(new Score(requiredScore, preferredScore, talentScore, total, recommended, matches));
    }

    /** 요건 한 줄의 판정. 비교할 기준이 없으면 빈 값. */
    Optional<Match> judge(UserFacts user, Requirement requirement) {
        if (requirement.kind() == RequirementKind.TALENT) {
            Long tag = requirement.talentTagId();
            return tag == null
                    ? Optional.empty()
                    : Optional.of(new Match(
                            requirement.id(),
                            user.talentTags().containsKey(tag),
                            user.talentTags().get(tag),
                            null));
        }
        return hasCriteria(requirement) ? Optional.of(judgeCriteria(user, requirement)) : Optional.empty();
    }

    private static boolean hasCriteria(Requirement requirement) {
        return !requirement.skills().isEmpty()
                || requirement.minCareerYears() != null
                || requirement.minEducation() != null;
    }

    private static Match judgeCriteria(UserFacts user, Requirement requirement) {
        List<List<UserSkill>> found = requirement.skills().stream()
                .map(required -> user.skills().stream()
                        .filter(mine -> satisfies(mine, required))
                        .toList())
                .toList();
        Boolean skills = found.isEmpty()
                ? null
                : Boolean.valueOf(
                        requirement.matchMode() == MatchMode.ALL
                                ? found.stream().noneMatch(List::isEmpty)
                                : found.stream().anyMatch(list -> !list.isEmpty()));
        Integer years = requirement.minCareerYears();
        Education education = requirement.minEducation();
        Checks checks = new Checks(
                skills,
                years == null ? null : Boolean.valueOf(user.careerYears() != null && user.careerYears() >= years),
                education == null
                        ? null
                        : Boolean.valueOf(
                                user.education() != null && user.education().compareTo(education) >= 0));
        boolean matched = checks.allMet();
        return new Match(requirement.id(), matched, matched ? foundIn(user, requirement, found) : null, checks);
    }

    private static boolean satisfies(UserSkill mine, RequiredSkill required) {
        boolean same = mine.skillId().equals(required.skillId())
                || (required.gradeGroup() != null
                        && required.gradeGroup().equals(mine.gradeGroup())
                        && mine.gradeRank() >= required.gradeRank());
        return same && (required.minScore() == null || (mine.score() != null && mine.score() >= required.minScore()));
    }

    // DocType 의 선언 순서가 이력서, 포트폴리오, 자기소개서다
    private static DocType foundIn(UserFacts user, Requirement requirement, List<List<UserSkill>> found) {
        if (!found.isEmpty()) {
            return found.stream()
                    .flatMap(List::stream)
                    .map(UserSkill::source)
                    .filter(Objects::nonNull)
                    .min(Comparator.naturalOrder())
                    .orElse(null);
        }
        if (requirement.minCareerYears() != null && user.careerYearsFrom() != null) {
            return user.careerYearsFrom();
        }
        return requirement.minEducation() != null ? user.educationFrom() : null;
    }

    private static long matched(List<Match> matches) {
        return matches.stream().filter(Match::matched).count();
    }

    private static BigDecimal part(int weight, long matched, int counted) {
        if (counted == 0) {
            return BigDecimal.ZERO;
        }
        return BigDecimal.valueOf(weight * matched).divide(BigDecimal.valueOf(counted), 2, RoundingMode.HALF_UP);
    }
}
