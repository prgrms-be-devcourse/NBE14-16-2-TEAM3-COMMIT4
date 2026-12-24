package com.back.domain.auth.support;

import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;

/**
 * 메일을 보내지 않고 기억만 하는 {@link RecordingEmailSender} 를 쓰게 한다.
 *
 * <p>메일이 필요한 테스트는 모두 이 설정 하나를 {@code @Import} 한다. 테스트마다 따로 만들면 스프링 컨텍스트(와 MySQL·Redis 컨테이너)가 그만큼
 * 더 떠서 메모리가 모자란다.
 */
@TestConfiguration
public class RecordingMailConfig {

    @Bean
    @Primary
    public RecordingEmailSender recordingEmailSender() {
        return new RecordingEmailSender();
    }
}
