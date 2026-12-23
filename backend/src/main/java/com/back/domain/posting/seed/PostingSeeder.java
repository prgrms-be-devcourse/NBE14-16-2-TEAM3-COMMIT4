package com.back.domain.posting.seed;

import java.nio.charset.StandardCharsets;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBooleanProperty;
import org.springframework.context.annotation.Profile;
import org.springframework.core.io.ClassPathResource;
import org.springframework.core.io.support.EncodedResource;
import org.springframework.jdbc.core.ConnectionCallback;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.init.ScriptUtils;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * 내 컴퓨터(local 프로필)에서만 넣는 시험용 공고. 서버가 켜질 때마다 db/seed/postings.sql 을 실행한다.
 *
 * <p>다시 실행해도 공고가 늘지 않고, 마감일 같은 날짜만 오늘 기준으로 새로 맞춘다. 끄려면 app.seed.enabled 를 false 로 둔다.
 *
 * <p>Flyway 에 넣지 않은 까닭: 운영 DB 에도 들어가고, 한 번만 실행되어 마감일이 낡는다.
 */
@Slf4j
@Profile("local")
@ConditionalOnBooleanProperty("app.seed.enabled")
@Component
@RequiredArgsConstructor
public class PostingSeeder implements ApplicationRunner {

    private static final ClassPathResource SCRIPT = new ClassPathResource("db/seed/postings.sql");

    private final JdbcTemplate jdbcTemplate;

    @Override
    @Transactional
    public void run(ApplicationArguments args) {
        seed();
        log.info("시험용 공고를 넣었습니다. 끄려면 SEED_ENABLED=false 로 켭니다.");
    }

    void seed() {
        jdbcTemplate.execute((ConnectionCallback<Void>) connection -> {
            ScriptUtils.executeSqlScript(connection, new EncodedResource(SCRIPT, StandardCharsets.UTF_8));
            return null;
        });
    }
}
