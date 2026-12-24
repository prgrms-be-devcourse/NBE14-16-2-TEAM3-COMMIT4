package com.back.domain.posting.seed;

import static org.assertj.core.api.Assertions.assertThat;

import com.back.domain.posting.entity.JobPosting;
import com.back.domain.posting.entity.PostingRequirement;
import com.back.support.IntegrationTest;
import jakarta.persistence.EntityManager;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;

@IntegrationTest
@Transactional
class PostingSeederTest {

    private static final String SEED = " from job_postings where source_url like 'https://example.com/jobs/seed-%' ";

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private EntityManager em;

    private PostingSeeder seeder;

    @BeforeEach
    void setUp() {
        seeder = new PostingSeeder(jdbcTemplate);
    }

    @Test
    @DisplayName("공고가 20개 넘게 들어가고 엔티티로 읽힌다")
    void insertsPostings() {
        seeder.seed();

        assertThat(count("select count(*)" + SEED)).isGreaterThan(20);
        assertThat(em.createQuery("select p from JobPosting p join fetch p.company", JobPosting.class)
                        .getResultList())
                .hasSize(count("select count(*)" + SEED));
        assertThat(em.createQuery("select r from PostingRequirement r", PostingRequirement.class)
                        .getResultList())
                .isNotEmpty();
    }

    @Test
    @DisplayName("화면과 추천에서 시험할 경우가 모두 있다")
    void coversCases() {
        seeder.seed();

        assertSeedExists("deadline is null");
        assertSeedExists("deadline < curdate()");
        assertSeedExists("deadline = curdate()");
        assertSeedExists("status = 'CLOSED' and source_removed_at is not null");
        assertSeedExists("first_collected_at > now() - interval 3 day");
        assertSeedExists("first_collected_at < now() - interval 3 day");

        assertSeedExists("min_career_years is null and max_career_years is null");
        assertSeedExists("min_career_years = 0 and max_career_years = 0");
        assertSeedExists("min_career_years = 0 and max_career_years is null");
        assertSeedExists("min_career_years = 0 and max_career_years = 5");
        assertSeedExists("min_career_years = 3 and max_career_years is null");

        String noRequirement =
                " and not exists (select 1 from posting_requirements r where r.posting_id = job_postings.id)";
        assertSeedExists("requirement_status = 'DONE'" + noRequirement);
        assertSeedExists("requirement_status = 'PENDING' and description is not null" + noRequirement);
        assertSeedExists("requirement_status = 'FAILED'" + noRequirement);
        assertSeedExists("description is null" + noRequirement);

        assertThat(jdbcTemplate.queryForList("select distinct kind from posting_requirements", String.class))
                .containsExactlyInAnyOrder("REQUIRED", "PREFERRED", "TALENT");
        assertThat(count("select count(*) from posting_requirements where kind = 'REQUIRED'"
                        + " and match_mode is null and min_career_years is null and min_education is null"))
                .as("기준 없는 필수 요건")
                .isPositive();
    }

    @Test
    @DisplayName("다시 실행해도 늘지 않고, 낡은 날짜와 상태는 새로 맞춘다")
    void rerunKeepsCountsAndRefreshesDates() {
        insertReferenceNames();
        seeder.seed();
        List<Integer> before = counts();
        jdbcTemplate.update("update job_postings set deadline = '2020-01-01', status = 'CLOSED',"
                + " first_collected_at = '2020-01-01' where source_url = 'https://example.com/jobs/seed-01'");

        seeder.seed();

        assertThat(counts()).isEqualTo(before);
        assertSeedExists("source_url like '%seed-01' and status = 'OPEN' and deadline = curdate() + interval 14 day"
                + " and first_collected_at > now() - interval 1 day");
    }

    @Test
    @DisplayName("다시 정리한 요건은 덮지 않는다")
    void keepsReorganizedRequirements() {
        insertReferenceNames();
        seeder.seed();
        Long postingId = jdbcTemplate.queryForObject("select id" + SEED + "and source_url like '%seed-01'", Long.class);
        jdbcTemplate.update("delete from posting_requirements where posting_id = ?", postingId);
        jdbcTemplate.update(
                "insert into posting_requirements (posting_id, kind, content) values (?, 'REQUIRED', '다시 정리한 요건')",
                postingId);

        seeder.seed();

        assertThat(jdbcTemplate.queryForList(
                        "select content from posting_requirements where posting_id = ?", String.class, postingId))
                .containsExactly("다시 정리한 요건");
    }

    @Test
    @DisplayName("요건이 0개로 정리된 공고에 처음 요건을 되살리지 않는다")
    void keepsEmptyRequirements() {
        seeder.seed();
        Long postingId = jdbcTemplate.queryForObject("select id" + SEED + "and source_url like '%seed-06'", Long.class);
        jdbcTemplate.update("delete from posting_requirements where posting_id = ?", postingId);

        seeder.seed();

        assertThat(count("select count(*) from posting_requirements where posting_id = " + postingId))
                .isZero();
    }

    @Test
    @DisplayName("이미 정해진 지역은 덮지 않는다")
    void keepsExistingRegion() {
        seeder.seed();
        jdbcTemplate.update("insert ignore into regions (name) values ('부산')");
        jdbcTemplate.update("update job_postings set region_id = (select id from regions where name = '부산')"
                + " where source_url like '%seed-06'");

        seeder.seed();
        assertSeedExists("source_url like '%seed-06' and region_id = (select id from regions where name = '부산')");

        insertReferenceNames();
        seeder.seed();
        assertSeedExists("source_url like '%seed-06' and region_id = (select id from regions where name = '부산')");
    }

    @Test
    @DisplayName("기술, 지역, 꼬리표 목록에는 아무것도 넣지 않는다")
    void doesNotTouchReferenceLists() {
        List<Integer> before = referenceCounts();

        seeder.seed();

        assertThat(referenceCounts()).isEqualTo(before);
    }

    @Test
    @DisplayName("목록이 나중에 생기면 다음 실행 때 이름으로 이어진다")
    void linksNamesAddedLater() {
        seeder.seed();
        insertReferenceNames();

        seeder.seed();

        assertThat(jdbcTemplate.queryForList(
                        "select s.name from job_posting_skills ps join skills s on s.id = ps.skill_id"
                                + " join job_postings p on p.id = ps.posting_id where p.source_url like '%seed-06'",
                        String.class))
                .containsExactly("Excel");
        assertThat(jdbcTemplate.queryForList(
                        "select s.name from posting_requirement_skills rs join skills s on s.id = rs.skill_id"
                                + " join posting_requirements r on r.id = rs.requirement_id"
                                + " where r.content = 'Excel로 표를 정리할 수 있는 분'",
                        String.class))
                .containsExactly("Excel");
        assertThat(jdbcTemplate.queryForList(
                        "select t.name from posting_requirements r join talent_tags t on t.id = r.talent_tag_id",
                        String.class))
                .contains("협업");
        assertSeedExists("source_url like '%seed-06' and region_id = (select id from regions where name = '서울')");
    }

    @Test
    @DisplayName("시험용 공고의 기술 이름은 처음 값의 같은 이름에 모두 이어진다")
    void linksEverySeedSkill() {
        seeder.seed();

        assertThat(jdbcTemplate.queryForList(
                        "select distinct s.name from job_posting_skills ps join skills s on s.id = ps.skill_id"
                                + " join job_postings p on p.id = ps.posting_id"
                                + " where p.source_url like 'https://example.com/jobs/seed-%'",
                        String.class))
                .containsExactlyInAnyOrder(
                        "Java",
                        "Spring Boot",
                        "MySQL",
                        "Docker",
                        "Kubernetes",
                        "React",
                        "TypeScript",
                        "SQL",
                        "Python",
                        "AWS",
                        "Kotlin",
                        "Swift",
                        "Excel",
                        "Photoshop",
                        "Illustrator",
                        "Figma",
                        "AutoCAD");
    }

    /** 이 시험이 잇는 이름을 넣는다. 처음 값으로 이미 있으면 그대로 쓴다. */
    private void insertReferenceNames() {
        jdbcTemplate.update("insert ignore into skills (name) values ('Excel')");
        jdbcTemplate.update("insert ignore into regions (name) values ('서울')");
        jdbcTemplate.update("insert ignore into talent_tags (name) values ('협업')");
    }

    private List<Integer> counts() {
        return List.of(
                count("select count(*) from companies"),
                count("select count(*) from job_postings"),
                count("select count(*) from job_posting_skills"),
                count("select count(*) from posting_requirements"),
                count("select count(*) from posting_requirement_skills"));
    }

    private List<Integer> referenceCounts() {
        return List.of(
                count("select count(*) from skills"),
                count("select count(*) from regions"),
                count("select count(*) from talent_tags"));
    }

    private void assertSeedExists(String condition) {
        assertThat(count("select count(*)" + SEED + "and " + condition))
                .as(condition)
                .isPositive();
    }

    private int count(String sql) {
        Integer count = jdbcTemplate.queryForObject(sql, Integer.class);
        return count == null ? 0 : count;
    }
}
