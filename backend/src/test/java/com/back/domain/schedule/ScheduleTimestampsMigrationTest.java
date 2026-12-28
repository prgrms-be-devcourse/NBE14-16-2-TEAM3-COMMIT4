package com.back.domain.schedule;

import static org.assertj.core.api.Assertions.assertThat;

import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.testcontainers.mysql.MySQLContainer;
import org.testcontainers.utility.DockerImageName;

/** 시각 칸이 생기기 전의 DB 에 일정이 있는 경우. V8 에서 멈춰야 해서 컨테이너를 따로 띄운다. */
class ScheduleTimestampsMigrationTest {

    @Test
    @DisplayName("이미 있는 일정의 두 시각은 그 일정이 달린 진행 단계 줄의 시각이 된다")
    void existingSchedules() {
        try (MySQLContainer mysql = new MySQLContainer(DockerImageName.parse("mysql:8.4"))) {
            mysql.start();
            DriverManagerDataSource dataSource =
                    new DriverManagerDataSource(mysql.getJdbcUrl(), mysql.getUsername(), mysql.getPassword());
            JdbcTemplate jdbc = new JdbcTemplate(dataSource);
            Flyway.configure().dataSource(dataSource).target("8").load().migrate();
            jdbc.update("insert into users (id, email, nickname) values (1, 'a@example.com', '사용자')");
            jdbc.update("insert into companies (id, name) values (1, '토스')");
            jdbc.update("insert into job_postings (id, company_id, source_type, title, source_url)"
                    + " values (1, 1, 'CRAWLED', '공고', 'https://example.com/1')");
            jdbc.update("insert into applications (id, user_id, posting_id, status) values (1, 1, 1, 'INTERVIEW')");
            jdbc.update("insert into application_status_histories (id, application_id, status, changed_at) values"
                    + " (1, 1, 'PREPARING', '2026-12-01 09:00:00.123456'), (2, 1, 'INTERVIEW', '2026-12-10 18:30:00')");
            jdbc.update("insert into schedules (id, application_id, status_history_id, kind, title, schedule_date)"
                    + " values (1, 1, 1, 'CODING_TEST', '코딩 테스트', '2026-12-05'),"
                    + " (2, 1, 2, 'INTERVIEW', '1차 면접', '2026-12-15')");

            Flyway.configure().dataSource(dataSource).target("9").load().migrate();

            assertThat(jdbc.queryForList(
                            "select concat_ws(' / ', title, created_at, updated_at) from schedules order by id",
                            String.class))
                    .containsExactly(
                            "코딩 테스트 / 2026-12-01 09:00:00.123456 / 2026-12-01 09:00:00.123456",
                            "1차 면접 / 2026-12-10 18:30:00.000000 / 2026-12-10 18:30:00.000000");
        }
    }
}
