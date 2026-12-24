package com.back.domain.user.sms;

import lombok.extern.slf4j.Slf4j;
import org.springframework.core.env.Environment;
import org.springframework.stereotype.Component;

/**
 * 문자를 보내지 않고 서버 로그에 남긴다. 문자 서비스가 정해질 때까지 쓰는 임시 구현이다.
 *
 * <p>local, test 프로필에서는 개발하며 코드를 볼 수 있게 그대로 찍는다. 그 밖의 환경(배포)에서는 코드는 찍지 않고 번호는 가린다. 배포 전에는
 * 실제로 보내는 구현으로 바꿔야 한다.
 */
@Slf4j
@Component
public class LoggingSmsSender implements SmsSender {

    private final boolean showSecrets;

    public LoggingSmsSender(Environment environment) {
        this.showSecrets = environment.matchesProfiles("local", "test");
    }

    @Override
    public void sendVerificationCode(String phoneNumber, String code) {
        if (showSecrets) {
            log.info("[문자 대신 로그] 휴대폰 인증 코드: {} → {}", phoneNumber, code);
        } else {
            log.warn("[문자 대신 로그] 휴대폰 인증 코드를 만들었지만 문자를 보내지 않았어요: {}", maskPhoneNumber(phoneNumber));
        }
    }

    /** {@code 01012345678} → {@code 010****5678}. */
    static String maskPhoneNumber(String phoneNumber) {
        if (phoneNumber.length() < 10) {
            return "***";
        }
        return phoneNumber.substring(0, 3) + "****" + phoneNumber.substring(phoneNumber.length() - 4);
    }
}
