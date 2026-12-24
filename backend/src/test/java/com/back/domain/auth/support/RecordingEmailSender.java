package com.back.domain.auth.support;

import com.back.domain.auth.mail.EmailSender;
import java.time.Duration;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/** 보낸 코드와 링크를 이메일별로 기억한다. 실제 메일 대신 쓴다. 고른 이메일로는 발송 실패를 흉내 낸다. */
public class RecordingEmailSender implements EmailSender {

    private final Map<String, String> codes = new ConcurrentHashMap<>();
    private final Map<String, String> links = new ConcurrentHashMap<>();
    private final Set<String> failing = ConcurrentHashMap.newKeySet();

    @Override
    public void sendSignupCode(String email, String code, Duration validFor) {
        failIfChosen(email);
        codes.put(email, code);
    }

    @Override
    public void sendPasswordResetLink(String email, String link, Duration validFor) {
        failIfChosen(email);
        links.put(email, link);
    }

    public void failFor(String email) {
        failing.add(email);
    }

    public void stopFailing(String email) {
        failing.remove(email);
    }

    public String lastCode(String email) {
        return codes.get(email);
    }

    public String lastLink(String email) {
        return links.get(email);
    }

    private void failIfChosen(String email) {
        if (failing.contains(email)) {
            throw new IllegalStateException("메일 발송 실패 (테스트)");
        }
    }
}
