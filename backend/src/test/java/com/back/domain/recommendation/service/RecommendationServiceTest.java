package com.back.domain.recommendation.service;

import static com.back.domain.recommendation.service.RecommendationStatus.BASE_RESUME_REQUIRED;
import static com.back.domain.recommendation.service.RecommendationStatus.CAREER_PROFILE_REQUIRED;
import static com.back.domain.recommendation.service.RecommendationStatus.NOT_ENOUGH_REQUIREMENTS;
import static com.back.domain.recommendation.service.RecommendationStatus.REQUIREMENTS_FAILED;
import static com.back.domain.recommendation.service.RecommendationStatus.REQUIREMENTS_NOT_READY;
import static com.back.domain.recommendation.service.RecommendationStatus.SCORED;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.back.global.exception.BusinessException;
import com.back.support.IntegrationTest;
import com.back.support.RecommendationFixture;
import io.micrometer.core.instrument.Meter;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Tag;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionTemplate;

@IntegrationTest
class RecommendationServiceTest {

    @Autowired
    private RecommendationService service;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private TransactionTemplate transaction;

    @Autowired
    private MeterRegistry meters;

    private RecommendationFixture fixture;
    private long userId;
    private long postingId;
    private long javaLine;
    private long awsLine;

    @BeforeEach
    void setUp() {
        fixture = new RecommendationFixture(jdbc);
        userId = fixture.user();
        postingId = fixture.posting();
        javaLine = fixture.requirement(postingId, "REQUIRED", "Java");
        awsLine = fixture.requirement(postingId, "REQUIRED", "AWS");
        fixture.requirement(postingId, "REQUIRED");
    }

    @AfterEach
    void cleanUp() {
        fixture.cleanUp();
    }

    private double counted(String result) {
        return meters.counter("recommendation.scores", "result", result).count();
    }

    private long timed(String scope) {
        return meters.timer("recommendation.duration", "scope", scope).count();
    }

    @Test
    @DisplayName("계산 수를 결과와 점수 없는 이유별로 센다")
    void countsResults() {
        // 다른 테스트가 남긴 계산이 뒤에서 같은 숫자를 올릴 수 있어 늘었는지만 본다
        double scored = counted("scored");
        double noProfile = counted("career_profile_required");
        double few = counted("not_enough_requirements");

        service.calculate(userId, postingId);
        fixture.profile(userId, 3, "Java");
        fixture.base(userId, "RESUME");
        service.calculate(userId, postingId);
        long one = fixture.posting();
        fixture.requirement(one, "REQUIRED", "Java");
        service.calculate(userId, one);

        assertThat(counted("career_profile_required") - noProfile).isGreaterThanOrEqualTo(1);
        assertThat(counted("scored") - scored).isGreaterThanOrEqualTo(1);
        assertThat(counted("not_enough_requirements") - few).isGreaterThanOrEqualTo(1);
    }

    @Test
    @DisplayName("회원 전체와 공고 전체 계산의 걸린 시간을 재고, 이름표에 회원이나 공고를 넣지 않는다")
    void timesCalculations() {
        fixture.profile(userId, 3, "Java");
        fixture.base(userId, "RESUME");
        long users = timed("user");
        long postings = timed("posting");

        service.calculateForUser(userId);
        service.calculateForPosting(postingId);

        assertThat(timed("user") - users).isGreaterThanOrEqualTo(1);
        assertThat(timed("posting") - postings).isGreaterThanOrEqualTo(1);
        assertThat(meters.getMeters().stream()
                        .map(Meter::getId)
                        .filter(id -> id.getName().startsWith("recommendation."))
                        .flatMap(id -> id.getTags().stream())
                        .map(Tag::getKey))
                .containsOnly("result", "scope");
    }

    /** 필수를 모두 맞히는 회원. 추천 여부가 점수가 아니라 조건에 달리게 한다. */
    private void fullScoreUser() {
        fixture.profile(userId, 3, "Java", "AWS");
        fixture.base(userId, "RESUME");
    }

    private String recalculated() {
        service.calculate(userId, postingId);
        return fixture.scores(userId, postingId).getFirst();
    }

    private void postingSet(String column, Object value) {
        jdbc.update("update job_postings set " + column + " = ? where id = ?", value, postingId);
    }

    private void companySize(String size) {
        jdbc.update(
                "update companies set company_size = ? where id = (select company_id from job_postings where id = ?)",
                size,
                postingId);
    }

    private long region(int index) {
        return jdbc.queryForList("select id from regions order by id", Long.class)
                .get(index);
    }

    @Test
    @DisplayName("공고 직무가 고른 직무와 다르면 점수는 두고 추천에서 뺀다. 비었거나 안 골랐으면 빼지 않는다")
    void jobCategoryCondition() {
        fullScoreUser();
        postingSet("job_category", "BACKEND");
        assertThat(recalculated()).isEqualTo("100.00|1|-");

        jdbc.update("insert into career_profile_job_categories (user_id, job_category) values (?, 'FRONTEND')", userId);
        assertThat(recalculated()).isEqualTo("100.00|0|-");
        postingSet("job_category", "FRONTEND");
        assertThat(recalculated()).isEqualTo("100.00|1|-");
        postingSet("job_category", null);
        assertThat(recalculated()).isEqualTo("100.00|1|-");
    }

    @Test
    @DisplayName("회사 크기가 고른 것과 다르면 추천에서 뺀다. 비었거나 안 골랐으면 빼지 않는다")
    void companySizeCondition() {
        fullScoreUser();
        companySize("LARGE");
        assertThat(recalculated()).isEqualTo("100.00|1|-");

        jdbc.update("insert into career_profile_company_sizes (user_id, company_size) values (?, 'MID')", userId);
        assertThat(recalculated()).isEqualTo("100.00|0|-");
        companySize("MID");
        assertThat(recalculated()).isEqualTo("100.00|1|-");
        companySize(null);
        assertThat(recalculated()).isEqualTo("100.00|1|-");
    }

    @Test
    @DisplayName("지역이 고른 지역과 다르면 추천에서 뺀다. 비었거나 안 골랐으면 빼지 않는다")
    void regionCondition() {
        fullScoreUser();
        postingSet("region_id", region(0));
        assertThat(recalculated()).isEqualTo("100.00|1|-");

        jdbc.update("insert into career_profile_regions (user_id, region_id) values (?, ?)", userId, region(1));
        assertThat(recalculated()).isEqualTo("100.00|0|-");
        postingSet("region_id", region(1));
        assertThat(recalculated()).isEqualTo("100.00|1|-");
        postingSet("region_id", null);
        assertThat(recalculated()).isEqualTo("100.00|1|-");
    }

    @Test
    @DisplayName("프로필과 베이스 문서의 기술을 합쳐 점수와 요건별 결과를 저장한다")
    void storesScoreAndMatches() {
        fixture.profile(userId, 3, "Java");
        fixture.base(userId, "RESUME");
        fixture.base(userId, "PORTFOLIO", "AWS");

        assertThat(service.calculate(userId, postingId)).isEqualTo(SCORED);

        assertThat(fixture.scores(userId, postingId)).containsExactly("100.00|1|-");
        assertThat(fixture.matches(userId, postingId)).containsExactly(javaLine + "|1|-", awsLine + "|1|PORTFOLIO");
    }

    @Test
    @DisplayName("프로필이나 베이스 이력서가 없으면 계산하지 않고 줄도 만들지 않는다")
    void needsProfileAndResume() {
        assertThat(service.calculate(userId, postingId)).isEqualTo(CAREER_PROFILE_REQUIRED);
        fixture.profile(userId, 3, "Java");
        fixture.base(userId, "PORTFOLIO", "Java");
        assertThat(service.calculate(userId, postingId)).isEqualTo(BASE_RESUME_REQUIRED);

        service.calculateForUser(userId);

        assertThat(fixture.scores(userId, postingId)).isEmpty();
    }

    @Test
    @DisplayName("요건 부족과 요건 정리 전후를 구분한다")
    void distinguishesPostingStates() {
        fixture.profile(userId, 3, "Java");
        fixture.base(userId, "RESUME");
        long few = fixture.posting();
        fixture.requirement(few, "REQUIRED", "Java");

        assertThat(service.calculate(userId, few)).isEqualTo(NOT_ENOUGH_REQUIREMENTS);
        assertThat(fixture.scores(userId, few)).isEmpty();
        jdbc.update("update job_postings set requirement_status = 'PENDING' where id = ?", few);
        assertThat(service.calculate(userId, few)).isEqualTo(REQUIREMENTS_NOT_READY);
        jdbc.update("update job_postings set requirement_status = 'FAILED' where id = ?", few);
        assertThat(service.calculate(userId, few)).isEqualTo(REQUIREMENTS_FAILED);
    }

    @Test
    @DisplayName("다시 계산해도 알림을 보낸 시각은 남는다")
    void keepsNotifiedAt() {
        fixture.profile(userId, 3, "Java", "AWS");
        fixture.base(userId, "RESUME");
        service.calculate(userId, postingId);
        jdbc.update("update recommendation_scores set notified_at = '2026-12-24 09:00:00' where user_id = ?", userId);

        jdbc.update("delete from career_profile_skills where user_id = ?", userId);
        service.calculateForUser(userId);

        assertThat(fixture.scores(userId, postingId)).containsExactly("0.00|0|2026-12-24 09:00:00.000000");
    }

    @Test
    @DisplayName("점수를 줄 수 없게 되면 줄은 두고 점수를 비우고 추천을 뺀다")
    void clearsScoreButKeepsRow() {
        fixture.profile(userId, 3, "Java", "AWS");
        fixture.base(userId, "RESUME");
        service.calculate(userId, postingId);
        jdbc.update("update recommendation_scores set notified_at = '2026-12-24 09:00:00' where user_id = ?", userId);

        jdbc.update("delete from base_documents where user_id = ?", userId);
        service.calculateForUser(userId);

        assertThat(fixture.scores(userId, postingId)).containsExactly("-|0|2026-12-24 09:00:00.000000");
        assertThat(fixture.matches(userId, postingId)).isEmpty();
    }

    @Test
    @DisplayName("회원 한 명의 전체 공고를 계산한다. 마감 공고는 이미 줄이 있을 때만 고친다")
    void calculatesEveryPostingOfUser() {
        fixture.profile(userId, 3, "Java", "AWS");
        fixture.base(userId, "RESUME");
        service.calculate(userId, postingId);
        long closed = fixture.posting();
        fixture.requirement(closed, "REQUIRED", "Java");
        fixture.requirement(closed, "REQUIRED", "Java");
        long open = fixture.posting();
        fixture.requirement(open, "REQUIRED", "Java");
        fixture.requirement(open, "REQUIRED", "Java");
        jdbc.update("update job_postings set status = 'CLOSED' where id in (?, ?)", postingId, closed);
        jdbc.update("delete from career_profile_skills where user_id = ?", userId);

        service.calculateForUser(userId);

        assertThat(fixture.scores(userId, postingId)).containsExactly("0.00|0|-");
        assertThat(fixture.scores(userId, open)).containsExactly("0.00|0|-");
        assertThat(fixture.scores(userId, closed)).isEmpty();
    }

    @Test
    @DisplayName("공고 하나를 대상 회원 모두에게 계산한다")
    void calculatesEveryUserOfPosting() {
        fixture.profile(userId, 3, "Java");
        fixture.base(userId, "RESUME");
        long other = fixture.user();
        fixture.profile(other, 3, "Java", "AWS");
        fixture.base(other, "RESUME");
        long notReady = fixture.user();

        service.calculateForPosting(postingId);

        assertThat(fixture.scores(userId, postingId)).containsExactly("50.00|0|-");
        assertThat(fixture.scores(other, postingId)).containsExactly("100.00|1|-");
        assertThat(fixture.scores(notReady, postingId)).isEmpty();
    }

    @Test
    @DisplayName("가져온 공고는 가져온 사람만 계산한다")
    void importedPostingOnlyForOwner() {
        fixture.profile(userId, 3, "Java");
        fixture.base(userId, "RESUME");
        long owner = fixture.user();
        fixture.profile(owner, 3, "Java");
        fixture.base(owner, "RESUME");
        long imported = fixture.posting(owner);
        fixture.requirement(imported, "REQUIRED", "Java");
        fixture.requirement(imported, "REQUIRED", "Java");

        service.calculateForPosting(imported);
        service.calculateForUser(userId);

        assertThat(fixture.scores(owner, imported)).containsExactly("100.00|1|-");
        assertThat(fixture.scores(userId, imported)).isEmpty();
        assertThatThrownBy(() -> service.calculate(userId, imported)).isInstanceOf(BusinessException.class);
    }

    @Test
    @DisplayName("같은 회원과 공고를 동시에 계산해도 오류 없이 한 줄만 남는다")
    void concurrentCalculations() throws Exception {
        fixture.profile(userId, 3, "Java");
        fixture.base(userId, "RESUME");

        try (var executor = Executors.newFixedThreadPool(4)) {
            List<Future<RecommendationStatus>> results = new ArrayList<>();
            for (int i = 0; i < 20; i++) {
                results.add(executor.submit(() -> service.calculate(userId, postingId)));
            }
            for (Future<RecommendationStatus> result : results) {
                assertThat(result.get()).isEqualTo(SCORED);
            }
        }

        assertThat(fixture.scores(userId, postingId)).containsExactly("50.00|0|-");
        assertThat(fixture.matches(userId, postingId)).hasSize(2);
    }

    @Test
    @DisplayName("프로필을 저장하는 중에 시작한 계산은 저장이 끝난 값을 읽는다")
    void waitsForProfileSave() throws Exception {
        fixture.profile(userId, 3, "Java", "AWS");
        fixture.base(userId, "RESUME");

        try (var executor = Executors.newSingleThreadExecutor()) {
            // 프로필 저장처럼 회원 행을 잠그고 고치는 중
            Future<RecommendationStatus> result = transaction.execute(status -> {
                jdbc.queryForList("select id from users where id = ? for update", userId);
                jdbc.update("delete from career_profile_skills where user_id = ?", userId);
                Future<RecommendationStatus> running = executor.submit(() -> service.calculate(userId, postingId));
                assertThatThrownBy(() -> running.get(1, TimeUnit.SECONDS)).isInstanceOf(TimeoutException.class);
                return running;
            });
            assertThat(result.get(10, TimeUnit.SECONDS)).isEqualTo(SCORED);
        }

        assertThat(fixture.scores(userId, postingId)).containsExactly("0.00|0|-");
    }

    @Test
    @DisplayName("프로필의 연차와 학력이 비어 있으면 베이스 이력서의 값을 쓴다")
    void fallsBackToResume() {
        fixture.profile(userId, null);
        long resume = fixture.base(userId, "RESUME");
        jdbc.update("update normalized_documents set career_years = 5, education = 'BACHELOR' where id = ?", resume);
        long posting = fixture.posting();
        long years = fixture.requirement(posting, "REQUIRED");
        long education = fixture.requirement(posting, "REQUIRED");
        jdbc.update("update posting_requirements set min_career_years = 3 where id = ?", years);
        jdbc.update("update posting_requirements set min_education = 'BACHELOR' where id = ?", education);

        service.calculate(userId, posting);

        assertThat(fixture.matches(userId, posting)).containsExactly(years + "|1|RESUME", education + "|1|RESUME");
    }

    @Test
    @DisplayName("프로필의 연차가 있으면 이력서보다 앞선다")
    void profileComesFirst() {
        fixture.profile(userId, 1);
        long resume = fixture.base(userId, "RESUME");
        jdbc.update("update normalized_documents set career_years = 5 where id = ?", resume);
        long posting = fixture.posting();
        long first = fixture.requirement(posting, "REQUIRED");
        long second = fixture.requirement(posting, "REQUIRED");
        jdbc.update("update posting_requirements set min_career_years = 3 where posting_id = ?", posting);

        service.calculate(userId, posting);

        assertThat(fixture.matches(userId, posting)).containsExactly(first + "|0|-", second + "|0|-");
    }

    @Test
    @DisplayName("베이스 검토의 인재상 꼬리표, 급, 시험 점수로도 판정한다")
    void talentGradeAndTestScore() {
        fixture.profile(userId, 3, "정보처리기사", "TOEIC");
        jdbc.update(
                "update career_profile_skills set score = 850"
                        + " where user_id = ? and skill_id = (select id from skills where name = 'TOEIC')",
                userId);
        fixture.base(userId, "RESUME");
        long coverLetter = fixture.base(userId, "COVER_LETTER");
        jdbc.update(
                "insert into normalized_document_talent_tags (normalized_document_id, talent_tag_id, origin)"
                        + " select ?, id, 'USER' from talent_tags where name = '협업'",
                coverLetter);
        long posting = fixture.posting();
        long grade = fixture.requirement(posting, "REQUIRED", "정보처리산업기사");
        long toeic = fixture.requirement(posting, "REQUIRED", "TOEIC");
        long tooHigh = fixture.requirement(posting, "REQUIRED", "TOEIC");
        long talent = fixture.requirement(posting, "TALENT");
        jdbc.update("update posting_requirement_skills set min_score = 800 where requirement_id = ?", toeic);
        jdbc.update("update posting_requirement_skills set min_score = 900 where requirement_id = ?", tooHigh);
        jdbc.update(
                "update posting_requirements set talent_tag_id = (select id from talent_tags where name = '협업')"
                        + " where id = ?",
                talent);

        service.calculate(userId, posting);

        assertThat(fixture.matches(userId, posting))
                .containsExactly(grade + "|1|-", toeic + "|1|-", tooHigh + "|0|-", talent + "|1|COVER_LETTER");
    }
}
