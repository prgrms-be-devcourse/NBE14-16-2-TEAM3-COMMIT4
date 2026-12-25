package com.back.domain.recommendation.service;

import static com.back.domain.posting.entity.RequirementKind.PREFERRED;
import static com.back.domain.posting.entity.RequirementKind.REQUIRED;
import static com.back.domain.posting.entity.RequirementKind.TALENT;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;

import com.back.domain.document.entity.DocType;
import com.back.domain.posting.entity.MatchMode;
import com.back.domain.posting.entity.RequirementKind;
import com.back.domain.recommendation.RecommendationProperties;
import com.back.domain.recommendation.service.ScoreCalculator.Match;
import com.back.domain.recommendation.service.ScoreCalculator.RequiredSkill;
import com.back.domain.recommendation.service.ScoreCalculator.Requirement;
import com.back.domain.recommendation.service.ScoreCalculator.Score;
import com.back.domain.recommendation.service.UserFacts.UserSkill;
import com.back.domain.reference.entity.Education;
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
                        user(skill(JAVA)), List.of(requirement(1, REQUIRED, JAVA), requirement(2, REQUIRED, AWS))))
                .isPresent();
    }

    @Test
    @DisplayName("기준 개수, 배점, 기준 점수는 설정으로 바꾼다")
    void settingsChangeTheResult() {
        List<Requirement> one = List.of(requirement(1, REQUIRED, JAVA));
        List<Requirement> half = List.of(requirement(1, REQUIRED, JAVA), requirement(2, REQUIRED, AWS));

        assertThat(calculator(60, 25, 15, 60, 1).calculate(user(skill(JAVA)), one))
                .isPresent();
        assertThat(calculator(80, 25, 15, 60, 2)
                        .calculate(user(skill(JAVA)), half)
                        .orElseThrow()
                        .required())
                .isEqualByComparingTo("40");
        // 비교할 것이 필수뿐이라 40 / 80 을 환산해 50 점이다
        assertThat(calculator(80, 25, 15, 50, 2)
                        .calculate(user(skill(JAVA)), half)
                        .orElseThrow()
                        .recommended())
                .isTrue();
        assertThat(calculator(80, 25, 15, 51, 2)
                        .calculate(user(skill(JAVA)), half)
                        .orElseThrow()
                        .recommended())
                .isFalse();
    }

    @Test
    @DisplayName("ALL 은 연결 기술이 모두 있어야 맞고 ANY 는 하나면 맞는다")
    void matchMode() {
        UserFacts javaOnly = user(skill(JAVA));

        assertThat(matched(javaOnly, line(MatchMode.ANY, null, null, need(JAVA), need(AWS))))
                .isTrue();
        assertThat(matched(javaOnly, line(MatchMode.ALL, null, null, need(JAVA), need(AWS))))
                .isFalse();
    }

    @Test
    @DisplayName("급은 같은 묶음에서 내 급이 요구 이상이면 맞는다")
    void grade() {
        Requirement industrial = line(MatchMode.ANY, null, null, new RequiredSkill(20L, "정보처리", 2, null));

        assertThat(matched(user(new UserSkill(30L, "정보처리", 3, null, null)), industrial))
                .isTrue();
        assertThat(matched(user(new UserSkill(10L, "정보처리", 1, null, null)), industrial))
                .isFalse();
        assertThat(matched(user(new UserSkill(30L, "전기", 3, null, null)), industrial))
                .isFalse();
    }

    @Test
    @DisplayName("시험 점수는 요구 점수 이상이어야 하고, 점수를 안 적었으면 맞지 않는다")
    void testScore() {
        Requirement toeic = line(MatchMode.ANY, null, null, new RequiredSkill(40L, null, null, 800));

        assertThat(matched(user(new UserSkill(40L, null, null, 800, null)), toeic))
                .isTrue();
        assertThat(matched(user(new UserSkill(40L, null, null, 795, null)), toeic))
                .isFalse();
        assertThat(matched(user(new UserSkill(40L, null, null, null, null)), toeic))
                .isFalse();
    }

    @Test
    @DisplayName("연차와 학력은 요구 이상이어야 하고 모르면 맞지 않는다")
    void careerYearsAndEducation() {
        Requirement threeYears = line(null, 3, null);
        Requirement bachelor = line(null, null, Education.BACHELOR);

        assertThat(matched(career(3, Education.MASTER), threeYears)).isTrue();
        assertThat(matched(career(2, null), threeYears)).isFalse();
        assertThat(matched(career(null, null), threeYears)).isFalse();
        assertThat(matched(career(null, Education.BACHELOR), bachelor)).isTrue();
        assertThat(matched(career(null, Education.ASSOCIATE), bachelor)).isFalse();
        assertThat(matched(career(null, null), bachelor)).isFalse();
    }

    @Test
    @DisplayName("한 줄에 기준이 여럿이면 모두 충족해야 맞는다")
    void everyCriterion() {
        Requirement javaThreeYears = line(MatchMode.ANY, 3, null, need(JAVA));

        assertThat(matched(user(skill(JAVA)), javaThreeYears)).isFalse();
    }

    @Test
    @DisplayName("우대사항은 기준 있는 줄의 비율, 인재상은 서로 다른 꼬리표의 비율로 점수를 준다")
    void preferredAndTalent() {
        UserFacts user = new UserFacts(List.of(skill(JAVA)), null, null, null, null, Map.of(1L, DocType.COVER_LETTER));

        Score score = calculator
                .calculate(
                        user,
                        List.of(
                                requirement(1, REQUIRED, JAVA),
                                requirement(2, REQUIRED, JAVA),
                                requirement(3, PREFERRED, JAVA),
                                requirement(4, PREFERRED, AWS),
                                requirement(5, PREFERRED),
                                talent(6, 1L),
                                talent(7, 1L),
                                talent(8, 2L),
                                talent(9, null)))
                .orElseThrow();

        assertThat(score.preferred()).isEqualByComparingTo("12.50");
        assertThat(score.talent()).isEqualByComparingTo("7.50");
        assertThat(score.total()).isEqualByComparingTo("80.00");
        assertThat(score.matches())
                .extracting(Match::requirementId, Match::matched)
                .containsExactly(
                        tuple(1L, true),
                        tuple(2L, true),
                        tuple(3L, true),
                        tuple(4L, false),
                        tuple(6L, true),
                        tuple(7L, true),
                        tuple(8L, false));
    }

    @Test
    @DisplayName("비교할 우대사항과 인재상이 없으면 있는 배점만으로 환산하고 세 칸에는 원래 점수를 둔다")
    void scalesByComparableWeights() {
        List<Requirement> threeOfFour = List.of(
                requirement(1, REQUIRED, JAVA),
                requirement(2, REQUIRED, JAVA),
                requirement(3, REQUIRED, JAVA),
                requirement(4, REQUIRED, AWS),
                requirement(5, PREFERRED),
                talent(6, null));

        Score score = calculator.calculate(user(skill(JAVA)), threeOfFour).orElseThrow();

        assertThat(score.required()).isEqualByComparingTo("45");
        assertThat(score.preferred()).isEqualByComparingTo("0");
        assertThat(score.talent()).isEqualByComparingTo("0");
        assertThat(score.total()).isEqualByComparingTo("75.00");
        assertThat(score.recommended()).isTrue();
    }

    @Test
    @DisplayName("우대사항과 인재상 가운데 하나만 있으면 그 배점까지 더해 환산한다")
    void scalesWithOneOptionalPart() {
        Requirement java = requirement(1, REQUIRED, JAVA);
        Requirement aws = requirement(2, REQUIRED, AWS);

        Score preferred = calculator
                .calculate(user(skill(JAVA)), List.of(java, aws, requirement(3, PREFERRED, JAVA)))
                .orElseThrow();
        Score talent = calculator
                .calculate(user(skill(JAVA)), List.of(java, aws, talent(3, 1L)))
                .orElseThrow();

        assertThat(preferred.total()).isEqualByComparingTo("64.71"); // 55 / 85
        assertThat(talent.total()).isEqualByComparingTo("40.00"); // 30 / 75
    }

    @Test
    @DisplayName("찾은 문서는 이력서, 포트폴리오, 자기소개서 순서로 고르고 프로필만으로 맞았으면 비운다")
    void foundIn() {
        UserSkill fromProfile = skill(JAVA);
        UserSkill inPortfolio = new UserSkill(JAVA, null, null, null, DocType.PORTFOLIO);
        UserSkill inResume = new UserSkill(JAVA, null, null, null, DocType.RESUME);
        UserSkill awsInCoverLetter = new UserSkill(AWS, null, null, null, DocType.COVER_LETTER);
        Requirement java = line(MatchMode.ANY, null, null, need(JAVA));
        Requirement both = line(MatchMode.ALL, null, null, need(JAVA), need(AWS));

        assertThat(match(user(fromProfile), java).foundIn()).isNull();
        assertThat(match(user(fromProfile, inPortfolio, inResume), java).foundIn())
                .isEqualTo(DocType.RESUME);
        assertThat(match(user(fromProfile, awsInCoverLetter), both).foundIn()).isEqualTo(DocType.COVER_LETTER);
        // 안 맞은 줄에는 일부 기술이 문서에 있어도 적지 않는다
        assertThat(match(user(inResume), both).foundIn()).isNull();
    }

    @Test
    @DisplayName("기술 기준이 없는 줄은 연차나 학력을 이력서에서 가져왔으면 이력서다")
    void foundInForCareer() {
        UserFacts fromResume =
                new UserFacts(List.of(), 5, DocType.RESUME, Education.BACHELOR, DocType.RESUME, Map.of());

        assertThat(match(fromResume, line(null, 3, null)).foundIn()).isEqualTo(DocType.RESUME);
        assertThat(match(fromResume, line(null, null, Education.BACHELOR)).foundIn())
                .isEqualTo(DocType.RESUME);
        assertThat(match(career(5, null), line(null, 3, null)).foundIn()).isNull();
    }

    /** 요건 한 줄을 두 번 넣어 필수 최소 개수를 채우고 첫 줄의 결과를 본다. */
    private Match match(UserFacts user, Requirement line) {
        return calculator
                .calculate(user, List.of(line, line))
                .orElseThrow()
                .matches()
                .getFirst();
    }

    private boolean matched(UserFacts user, Requirement line) {
        return match(user, line).matched();
    }

    private static Requirement line(MatchMode mode, Integer years, Education education, RequiredSkill... skills) {
        return new Requirement(1L, REQUIRED, null, mode, years, education, List.of(skills));
    }

    private static RequiredSkill need(long skillId) {
        return new RequiredSkill(skillId, null, null, null);
    }

    private static Requirement talent(long id, Long tagId) {
        return new Requirement(id, TALENT, tagId, null, null, null, List.of());
    }

    private static UserFacts career(Integer years, Education education) {
        return new UserFacts(List.of(), years, null, education, null, Map.of());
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
