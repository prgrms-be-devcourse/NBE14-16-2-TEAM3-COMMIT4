package com.back.domain.user.sms;

/**
 * 인증 문자를 보낸다.
 *
 * <p>팀이 문자 서비스를 아직 정하지 않아서 지금은 {@link LoggingSmsSender}만 있다. 정해지면 실제로 보내는 구현을 더하고 그것을 빈으로
 * 쓴다.
 */
public interface SmsSender {

    /**
     * 휴대폰 인증 코드(6자리)를 보낸다. 보내지 못하면 예외를 던진다.
     *
     * @param phoneNumber 숫자만 있는 번호. 예: {@code 01012345678}
     */
    void sendVerificationCode(String phoneNumber, String code);
}
