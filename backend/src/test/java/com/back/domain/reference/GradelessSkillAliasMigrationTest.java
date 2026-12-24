package com.back.domain.reference;

import static org.assertj.core.api.Assertions.assertThat;

import com.back.support.IntegrationTest;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;

@IntegrationTest
class GradelessSkillAliasMigrationTest {

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Test
    @DisplayName("급 없이 적은 자격증 이름은 가장 낮은 급이 된다")
    void lowestGrade() {
        List<String> aliases = jdbcTemplate.queryForList(
                "select concat(a.alias, '>', s.name) from skill_aliases a join skills s on s.id = a.skill_id"
                        + " where a.alias in ('컴활', '컴퓨터활용능력', '전산세무', '전산회계', '운전면허', '자동차 운전면허',"
                        + " '운전면허증', '사회복지사', '사회복지사 자격증', '직업상담사', '생활스포츠지도사')",
                String.class);

        assertThat(aliases)
                .containsExactlyInAnyOrder(
                        "컴활>컴퓨터활용능력 2급",
                        "컴퓨터활용능력>컴퓨터활용능력 2급",
                        "전산세무>전산세무 2급",
                        "전산회계>전산회계 2급",
                        "운전면허>2종 보통 운전면허",
                        "자동차 운전면허>2종 보통 운전면허",
                        "운전면허증>2종 보통 운전면허",
                        "사회복지사>사회복지사 2급",
                        "사회복지사 자격증>사회복지사 2급",
                        "직업상담사>직업상담사 2급",
                        "생활스포츠지도사>생활스포츠지도사 2급");
    }
}
