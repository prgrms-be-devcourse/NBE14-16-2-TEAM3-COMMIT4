package com.back.domain.auth.mail;

import java.time.Duration;

/** 인증 메일을 보낸다. 어떤 구현을 쓸지는 {@link EmailSenderConfig} 가 정한다. 보내지 못하면 예외를 던진다. */
public interface EmailSender {

    /**
     * 가입 이메일 인증 코드(6자리)를 보낸다.
     *
     * @param validFor 코드를 쓸 수 있는 시간. 메일에 적는다
     */
    void sendSignupCode(String email, String code, Duration validFor);

    /**
     * 비밀번호 재설정 링크를 보낸다. 링크에 토큰이 들어 있다.
     *
     * @param validFor 링크를 쓸 수 있는 시간. 메일에 적는다
     */
    void sendPasswordResetLink(String email, String link, Duration validFor);
}
