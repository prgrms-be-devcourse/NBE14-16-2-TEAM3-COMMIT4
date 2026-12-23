package com.back.domain.posting.seed;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.test.context.ConfigDataApplicationContextInitializer;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.jdbc.core.JdbcTemplate;

/** 어느 프로필에서 시험용 공고가 들어가는지. 프로필마다 실제 설정 파일(application-*.yml)을 읽어 확인한다. */
class PostingSeederProfileTest {

    @Test
    @DisplayName("local 프로필에서는 켜진다")
    void enabledInLocal() {
        runner("local").run(context -> assertThat(context).hasSingleBean(PostingSeeder.class));
    }

    @Test
    @DisplayName("local 프로필이어도 SEED_ENABLED=false 이면 꺼진다")
    void disabledByProperty() {
        runner("local")
                .withPropertyValues("SEED_ENABLED=false")
                .run(context -> assertThat(context).doesNotHaveBean(PostingSeeder.class));
    }

    @ParameterizedTest
    @ValueSource(strings = {"prod", "test"})
    @DisplayName("운영과 테스트 프로필에서는 설정을 켜도 들어가지 않는다")
    void absentOutsideLocal(String profile) {
        runner(profile)
                .withPropertyValues("app.seed.enabled=true")
                .run(context -> assertThat(context).hasNotFailed().doesNotHaveBean(PostingSeeder.class));
    }

    private ApplicationContextRunner runner(String profile) {
        return new ApplicationContextRunner()
                .withPropertyValues("spring.profiles.active=" + profile)
                .withInitializer(new ConfigDataApplicationContextInitializer())
                .withBean(JdbcTemplate.class, () -> mock(JdbcTemplate.class))
                .withUserConfiguration(PostingSeeder.class);
    }
}
