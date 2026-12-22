package com.back;

import com.back.support.TestcontainersConfiguration;
import org.springframework.boot.SpringApplication;

/**
 * docker compose 없이 서버를 띄워 보고 싶을 때 쓴다. MySQL·Redis 컨테이너를 알아서 켠다.
 *
 * <p>실행: {@code ./gradlew bootTestRun}
 */
public class TestBackendApplication {

    public static void main(String[] args) {
        SpringApplication.from(BackendApplication::main)
                .with(TestcontainersConfiguration.class)
                .withAdditionalProfiles("test")
                .run(args);
    }
}
