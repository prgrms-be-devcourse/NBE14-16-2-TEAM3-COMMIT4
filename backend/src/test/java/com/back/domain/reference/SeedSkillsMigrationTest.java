package com.back.domain.reference;

import static org.assertj.core.api.Assertions.assertThat;

import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.testcontainers.mysql.MySQLContainer;
import org.testcontainers.utility.DockerImageName;

/** 처음 값을 넣기 전의 DB 에 손으로 넣은 스킬이 있는 경우. 빈 DB 에서 시작해야 해서 컨테이너를 따로 띄운다. */
class SeedSkillsMigrationTest {

    @Test
    @DisplayName("같은 이름의 스킬과 다른 이름이 이미 있어도 V5 가 성공하고 기존 행의 id 는 그대로다")
    void existingSkills() {
        try (MySQLContainer mysql = new MySQLContainer(DockerImageName.parse("mysql:8.4"))) {
            mysql.start();
            DriverManagerDataSource dataSource =
                    new DriverManagerDataSource(mysql.getJdbcUrl(), mysql.getUsername(), mysql.getPassword());
            JdbcTemplate jdbc = new JdbcTemplate(dataSource);
            Flyway.configure().dataSource(dataSource).target("4").load().migrate();
            jdbc.update("insert into skills (id, name) values (901, 'java'), (902, 'TOEIC'), (903, '컴퓨터활용능력 1급')");
            jdbc.update("insert into skill_aliases (alias, skill_id) values ('자바', 902)");

            Flyway.configure().dataSource(dataSource).target("5").load().migrate();

            assertThat(jdbc.queryForList(
                            "select concat_ws(':', id, name, grade_group, grade_rank, max_score) from skills"
                                    + " where name in ('Java', 'TOEIC', '컴퓨터활용능력 1급') order by id",
                            String.class))
                    .containsExactly("901:java", "902:TOEIC:990", "903:컴퓨터활용능력 1급:컴퓨터활용능력:2");
            assertThat(jdbc.queryForObject("select skill_id from skill_aliases where alias = '자바'", Long.class))
                    .isEqualTo(902L);
            assertThat(jdbc.queryForObject(
                            "select s.name from skill_aliases a join skills s on s.id = a.skill_id where a.alias = '토익'",
                            String.class))
                    .isEqualTo("TOEIC");
        }
    }
}
