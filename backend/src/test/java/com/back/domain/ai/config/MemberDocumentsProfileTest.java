package com.back.domain.ai.config;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.ConfigDataApplicationContextInitializer;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

/** 회원 문서를 AI 에 보내는 설정의 프로필별 기본값 (CM4-130). */
class MemberDocumentsProfileTest {

    private static final String KEY = "app.ai.member-documents-enabled";

    @Test
    @DisplayName("배포 프로필은 적지 않으면 막고, 맥 기본값은 연다")
    void defaults() {
        runner("prod")
                .run(context ->
                        assertThat(context.getEnvironment().getProperty(KEY)).isEqualTo("false"));
        runner("local")
                .run(context ->
                        assertThat(context.getEnvironment().getProperty(KEY)).isEqualTo("true"));
    }

    @Test
    @DisplayName("배포에서도 환경 변수 하나로 연다")
    void opensByEnvironmentVariable() {
        runner("prod")
                .withPropertyValues("AI_MEMBER_DOCUMENTS_ENABLED=true")
                .run(context ->
                        assertThat(context.getEnvironment().getProperty(KEY)).isEqualTo("true"));
    }

    private ApplicationContextRunner runner(String profile) {
        return new ApplicationContextRunner()
                .withPropertyValues("spring.profiles.active=" + profile)
                .withInitializer(new ConfigDataApplicationContextInitializer());
    }
}
