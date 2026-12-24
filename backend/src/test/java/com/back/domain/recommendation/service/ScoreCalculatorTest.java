package com.back.domain.recommendation.service;

import static com.back.domain.posting.entity.RequirementKind.REQUIRED;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;

import com.back.domain.posting.entity.MatchMode;
import com.back.domain.posting.entity.RequirementKind;
import com.back.domain.recommendation.RecommendationProperties;
import com.back.domain.recommendation.service.ScoreCalculator.Match;
import com.back.domain.recommendation.service.ScoreCalculator.RequiredSkill;
import com.back.domain.recommendation.service.ScoreCalculator.Requirement;
import com.back.domain.recommendation.service.ScoreCalculator.Score;
import com.back.domain.recommendation.service.UserFacts.UserSkill;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class ScoreCalculatorTest {

    private static final long JAVA = 1;
    private static final long AWS = 2;

    private final ScoreCalculator calculator = calculator(60, 25, 15, 60, 2);

    @Test
    @DisplayName("기준 없는 요건은 분모에서 뺀다: 4개 중 1개를 빼고 3개 중 2개면 2/3")
    void skipsRequirementWithoutCriteria() {
        Score score = calculator
                .calculate(
                        user(skill(JAVA)),
                        List.of(
                                requirement(1, REQUIRED, JAVA),
                                requirement(2, REQUIRED, JAVA),
                                requirement(3, REQUIRED, AWS),
                                requirement(4, REQUIRED)))
                .orElseThrow();

        assertThat(score.required()).isEqualByComparingTo("40.00");
        assertThat(score.matches())
                .extracting(Match::requirementId, Match::matched)
                .containsExactly(tuple(1L, true), tuple(2L, true), tuple(3L, false));
    }

    @Test
    @DisplayName("비교할 필수 요건이 1개면 점수가 없고 2개면 나온다")
    void needsTwoComparableRequirements() {
        assertThat(calculator.calculate(
                        user(skill(JAVA)), List.of(requirement(1, REQUIRED, JAVA), requirement(2, REQUIRED))))
                .isEmpty();
        assertThat(calculator.calculate(
                        user(skill(JAVA)),
                        List.of(requirement(1, REQUIRED, JAVA), requirement(2, REQUIRED, AWS))))
                .isPresent();
    }

    @Test
    @DisplayName("기준 개수, 배점, 기준 점수는 설정으로 바꾼다")
    void settingsChangeTheResult() {
        List<Requirement> one = List.of(requirement(1, REQUIRED, JAVA));
        List<Requirement> half = List.of(requirement(1, REQUIRED, JAVA), requirement(2, REQUIRED, AWS));

        assertThat(calculator(60, 25, 15, 60, 1).calculate(user(skill(JAVA)), one)).isPresent();
        assertThat(calculator(80, 25, 15, 60, 2)
                        .calculate(user(skill(JAVA)), half)
                        .orElseThrow()
                        .required())
                .isEqualByComparingTo("40");
        assertThat(calculator(80, 25, 15, 40, 2)
                        .calculate(user(skill(JAVA)), half)
                        .orElseThrow()
                        .recommended())
                .isTrue();
        assertThat(calculator(80, 25, 15, 41, 2)
                        .calculate(user(skill(JAVA)), half)
                        .orElseThrow()
                        .recommended())
                .isFalse();
    }

    private static ScoreCalculator calculator(int required, int preferred, int talent, int recommend, int minCount) {
        return new ScoreCalculator(new RecommendationProperties(required, preferred, talent, recommend, minCount));
    }

    private static UserFacts user(UserSkill... skills) {
        return new UserFacts(Arrays.asList(skills), null, null, null, null, Map.of());
    }

    private static UserSkill skill(long id) {
        return new UserSkill(id, null, null, null, null);
    }

    /** 기술 기준만 있는 요건. 기술이 없으면 아무 기준도 없는 요건이다. */
    private static Requirement requirement(long id, RequirementKind kind, long... skillIds) {
        List<RequiredSkill> skills = Arrays.stream(skillIds)
                .mapToObj(skillId -> new RequiredSkill(skillId, null, null, null))
                .toList();
        return new Requirement(id, kind, null, skills.isEmpty() ? null : MatchMode.ANY, null, null, skills);
    }
}
