package com.back.domain.user.sms;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.mock.env.MockEnvironment;

@ExtendWith(OutputCaptureExtension.class)
class LoggingSmsSenderTest {

    @Test
    @DisplayName("배포 로그에는 코드를 남기지 않고 번호 가운데를 가린다")
    void hidesSecretsInProd(CapturedOutput output) {
        MockEnvironment prod = new MockEnvironment();
        prod.setActiveProfiles("prod");

        new LoggingSmsSender(prod).sendVerificationCode("01012345678", "193847");

        assertThat(output).contains("010****5678").doesNotContain("193847").doesNotContain("01012345678");
    }
}
