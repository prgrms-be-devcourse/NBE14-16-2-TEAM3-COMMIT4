package com.back.domain.reference.controller;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.empty;
import static org.hamcrest.Matchers.hasItems;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.back.domain.reference.entity.Region;
import com.back.domain.reference.entity.Skill;
import com.back.domain.reference.entity.TalentTag;
import com.back.support.IntegrationTest;
import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Transactional;

/** 기준 데이터 조회 API. 처음 값이 들어와도 깨지지 않게 이 테스트만 쓰는 이름으로 확인한다. 모두 로그인 없이 부른다. */
@IntegrationTest
@AutoConfigureMockMvc
@Transactional
class ReferenceControllerTest {

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private EntityManager em;

    @ParameterizedTest
    @ValueSource(strings = {"zq회계", "ZQ회계", "  zq회계  ", "q회"})
    @DisplayName("이름에 검색어가 들어간 스킬만 이름 순으로 준다. 대소문자와 앞뒤 빈칸은 가리지 않는다")
    void searchSkills(String query) throws Exception {
        saveSkills("Zq회계 프로그램", "Zq회계 감사", "Zq용접");

        mockMvc.perform(get("/api/v1/skills").param("query", query))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.success").value(true))
                .andExpect(jsonPath("$.data[*].name").value(contains("Zq회계 감사", "Zq회계 프로그램")))
                .andExpect(jsonPath("$.data[0].id").isNumber());
    }

    @Test
    @DisplayName("검색어가 없거나 빈칸뿐이면 스킬을 전부 준다")
    void allSkills() throws Exception {
        saveSkills("Zq회계", "Zq용접");

        mockMvc.perform(get("/api/v1/skills"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data[*].name").value(hasItems("Zq회계", "Zq용접")));
        mockMvc.perform(get("/api/v1/skills").param("query", "  "))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data[*].name").value(hasItems("Zq회계", "Zq용접")));
    }

    @Test
    @DisplayName("점수를 받는 스킬은 만점을, 그 밖의 스킬은 null 을 준다")
    void maxScore() throws Exception {
        saveSkills("Zq시험", "Zq용접");
        em.createNativeQuery("update skills set max_score = 990 where name = 'Zq시험'")
                .executeUpdate();
        em.clear();

        mockMvc.perform(get("/api/v1/skills").param("query", "zq"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data[*].name").value(contains("Zq시험", "Zq용접")))
                .andExpect(jsonPath("$.data[*].maxScore").value(contains(990, null)));
    }

    @Test
    @DisplayName("맞는 스킬이 없으면 빈 목록을 준다")
    void noSkill() throws Exception {
        mockMvc.perform(get("/api/v1/skills").param("query", "zq없는스킬"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data").value(empty()));
    }

    @Test
    @DisplayName("검색어의 % 와 _ 는 아무 글자가 아니라 그 글자 그대로 찾는다")
    void wildcardIsLiteral() throws Exception {
        saveSkills("Zq100%", "Zq100점", "Zq_a", "Zqba");

        mockMvc.perform(get("/api/v1/skills").param("query", "zq100%"))
                .andExpect(jsonPath("$.data[*].name").value(contains("Zq100%")));
        mockMvc.perform(get("/api/v1/skills").param("query", "zq_"))
                .andExpect(jsonPath("$.data[*].name").value(contains("Zq_a")));
    }

    @Test
    @DisplayName("지역을 넣은 순서대로 준다")
    void regions() throws Exception {
        em.persist(new Region("Zq나지역"));
        em.persist(new Region("Zq가지역"));

        mockMvc.perform(get("/api/v1/regions"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data[?(@.name =~ /Zq.*/)].name").value(contains("Zq나지역", "Zq가지역")))
                .andExpect(jsonPath("$.data[0].id").isNumber());
    }

    @Test
    @DisplayName("인재상 꼬리표를 넣은 순서대로 준다")
    void talentTags() throws Exception {
        em.persist(new TalentTag("Zq협업"));
        em.persist(new TalentTag("Zq성장"));

        mockMvc.perform(get("/api/v1/talent-tags"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data[?(@.name =~ /Zq.*/)].name").value(contains("Zq협업", "Zq성장")))
                .andExpect(jsonPath("$.data[0].id").isNumber());
    }

    @Test
    @DisplayName("처음 값으로 지역 18개와 인재상 꼬리표 8개가 정해진 순서로 들어 있다")
    void seedValues() throws Exception {
        mockMvc.perform(get("/api/v1/regions"))
                .andExpect(jsonPath("$.data[0:18].name")
                        .value(contains(
                                "서울", "부산", "대구", "인천", "전남광주", "대전", "울산", "세종", "경기", "강원", "충북", "충남", "전북", "경북",
                                "경남", "제주", "원격", "해외")));
        mockMvc.perform(get("/api/v1/talent-tags"))
                .andExpect(jsonPath("$.data[0:8].name")
                        .value(contains("주도성", "협업", "성장", "문제 해결", "소통", "책임감", "도전", "꼼꼼함")));
    }

    @Test
    @DisplayName("다른 이름으로도 찾아 대표 이름을 한 번만 준다")
    void searchByAlias() throws Exception {
        saveSkills("Zq Excel", "Zq Word");
        saveAliases("Zq Excel", "zq엑셀", "zq엑셀 프로그램");
        saveAliases("Zq Word", "zq워드_");

        mockMvc.perform(get("/api/v1/skills").param("query", "ZQ엑셀"))
                .andExpect(jsonPath("$.data[*].name").value(contains("Zq Excel")));
        mockMvc.perform(get("/api/v1/skills").param("query", "zq워드_"))
                .andExpect(jsonPath("$.data[*].name").value(contains("Zq Word")));
        mockMvc.perform(get("/api/v1/skills").param("query", "zq엑_"))
                .andExpect(jsonPath("$.data").value(empty()));
    }

    @Test
    @DisplayName("이름이 맞는 스킬과 다른 이름이 맞는 스킬을 합쳐 이름 순으로 준다")
    void nameAndAliasTogether() throws Exception {
        saveSkills("Zq회계", "Zq장부");
        saveAliases("Zq장부", "Zq회계 장부");
        saveAliases("Zq회계", "Zq회계학");

        mockMvc.perform(get("/api/v1/skills").param("query", "zq회계"))
                .andExpect(jsonPath("$.data[*].name").value(contains("Zq장부", "Zq회계")));
    }

    @Test
    @DisplayName("처음 값의 스킬이 다른 이름, 급, 만점과 함께 들어 있다")
    void seededSkills() throws Exception {
        mockMvc.perform(get("/api/v1/skills").param("query", "자바스크립트"))
                .andExpect(jsonPath("$.data[*].name").value(contains("JavaScript")));
        assertThat(jdbcTemplate.queryForList(
                        "select concat(name, ':', grade_group, ':', grade_rank) from skills"
                                + " where name in ('컴퓨터활용능력 1급', '컴퓨터활용능력 2급') order by grade_rank",
                        String.class))
                .containsExactly("컴퓨터활용능력 2급:컴퓨터활용능력:1", "컴퓨터활용능력 1급:컴퓨터활용능력:2");
        assertThat(jdbcTemplate.queryForObject("select max_score from skills where name = 'TOEIC'", Integer.class))
                .isEqualTo(990);
    }

    @Test
    @DisplayName("다른 이름으로 찾은 시험에도 만점이 온다")
    void maxScoreBySearch() throws Exception {
        mockMvc.perform(get("/api/v1/skills").param("query", "토익"))
                .andExpect(jsonPath("$.data[?(@.name == 'TOEIC')].maxScore").value(contains(990)));
    }

    @Test
    @DisplayName("급 없이 적힌 다른 이름은 아직 넣지 않는다")
    void aliasesWithoutGradeAreLeftOut() {
        assertThat(jdbcTemplate.queryForList(
                        "select alias from skill_aliases where alias in"
                                + " ('컴활', '전산회계', '전산세무', '사회복지사', '직업상담사', '생활스포츠지도사', '운전면허',"
                                + " '컴퓨터활용능력', '사회복지사 자격증', '자동차 운전면허', '운전면허증')",
                        String.class))
                .isEmpty();
    }

    @Test
    @DisplayName("다른 이름은 어떤 스킬의 대표 이름과도 같지 않다")
    void noAliasEqualsName() {
        assertThat(jdbcTemplate.queryForList(
                        "select a.alias from skill_aliases a join skills s on s.name = a.alias", String.class))
                .isEmpty();
    }

    private void saveAliases(String skill, String... aliases) {
        for (String alias : aliases) {
            jdbcTemplate.update(
                    "insert into skill_aliases (alias, skill_id) select ?, id from skills where name = ?",
                    alias,
                    skill);
        }
    }

    private void saveSkills(String... names) {
        for (String name : names) {
            em.persist(new Skill(name));
        }
        em.flush();
    }
}
