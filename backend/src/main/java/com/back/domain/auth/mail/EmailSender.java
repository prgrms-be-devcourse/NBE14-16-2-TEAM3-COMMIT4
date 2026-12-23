package com.back.domain.auth.mail;

/**
 * 인증 메일을 보낸다.
 *
 * <p>팀이 메일 서비스를 아직 정하지 않아서 지금은 {@link LoggingEmailSender}만 있다. 정해지면 실제로 보내는 구현을 더하고 그것을
 * 빈으로 쓴다.
 */
public interface EmailSender {

    /** 가입 이메일 인증 코드(6자리)를 보낸다. */
    void sendSignupCode(String email, String code);

    /** 비밀번호 재설정 링크를 보낸다. 링크에 토큰이 들어 있다. */
    void sendPasswordResetLink(String email, String link);
}
