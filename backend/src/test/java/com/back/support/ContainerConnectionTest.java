package com.back.support;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.LocalDateTime;
import java.time.ZoneId;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.jdbc.core.JdbcTemplate;

@IntegrationTest
class ContainerConnectionTest {

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private StringRedisTemplate redisTemplate;

    @Test
    @DisplayName("테스트는 H2 가 아니라 MySQL 8.4 에 붙는다")
    void mysql() {
        String version = jdbcTemplate.queryForObject("select version()", String.class);

        assertThat(version).startsWith("8.4");
    }

    @Test
    @DisplayName("DB 연결의 세션 시간대는 한국 시간(+09:00)이다")
    void sessionTimeZone() {
        String timeZone = jdbcTemplate.queryForObject("select @@session.time_zone", String.class);

        assertThat(timeZone).isEqualTo("+09:00");
    }

    @Test
    @DisplayName("Java 가 DB 에 넣는 현재 시각은 DB 의 현재 시각과 같다")
    void javaTimeMatchesDatabaseTime() {
        Long minutesApart = jdbcTemplate.queryForObject(
                "select timestampdiff(minute, ?, now(6))", Long.class, LocalDateTime.now(ZoneId.systemDefault()));

        assertThat(minutesApart).isZero();
    }

    @Test
    @DisplayName("Redis 에 값을 쓰고 읽을 수 있다")
    void redis() {
        redisTemplate.opsForValue().set("connection-test", "ok");

        assertThat(redisTemplate.opsForValue().get("connection-test")).isEqualTo("ok");
    }
}
