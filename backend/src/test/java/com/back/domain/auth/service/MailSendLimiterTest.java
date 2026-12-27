package com.back.domain.auth.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.back.domain.auth.config.MailLimitProperties;
import com.back.domain.auth.mail.EmailSender;
import com.back.domain.auth.repository.EmailCodeRepository;
import com.back.domain.auth.repository.PasswordResetTokenRepository;
import com.back.domain.auth.support.MailLimits;
import com.back.domain.user.entity.User;
import com.back.domain.user.repository.UserRepository;
import com.back.global.exception.BusinessException;
import com.back.support.IntegrationTest;
import jakarta.mail.MessagingException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.stubbing.Answer;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.dao.QueryTimeoutException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.RedisScript;
import org.springframework.mail.MailAuthenticationException;
import org.springframework.mail.MailException;
import org.springframework.mail.MailPreparationException;
import org.springframework.mail.MailSendException;
import org.springframework.mail.javamail.JavaMailSenderImpl;
import org.springframework.test.util.ReflectionTestUtils;

/** 인증 메일 횟수 제한을 실제 Redis 로 확인한다. 시각은 테스트가 정한다. */
@IntegrationTest
@ExtendWith(OutputCaptureExtension.class)
class MailSendLimiterTest {

    private static final String IP = "203.0.113.1";
    private static final Runnable SAVED = () -> {};
    private static final Runnable SENT = () -> {};

    @Autowired
    private StringRedisTemplate redis;

    private final MovableClock clock = new MovableClock();

    @BeforeEach
    @AfterEach
    void clear() {
        MailLimits.clear(redis);
    }

    @Test
    @DisplayName("한 IP 는 가입 코드와 재설정 메일을 합쳐 상한까지만 보낸다. 다른 IP 는 보낼 수 있다")
    void perIp() {
        MailSendLimiter limiter = limiter(2, 10, 10);
        limiter.sendSignup(IP, SAVED, SENT);
        limiter.sendPasswordReset(IP, SAVED, SENT);

        assertLimited(() -> limiter.sendSignup(IP, SAVED, SENT));
        assertLimited(() -> limiter.sendPasswordReset(IP, SAVED, SENT));
        assertAllowed(() -> limiter.sendSignup("203.0.113.2", SAVED, SENT));
    }

    @Test
    @DisplayName("막힌 요청은 서버 전체 횟수를 쓰지 않는다")
    void blockedRequestsAreNotCounted() {
        MailSendLimiter limiter = limiter(1, 2, 2);
        limiter.sendSignup(IP, SAVED, SENT);
        for (int i = 0; i < 5; i++) {
            assertLimited(() -> limiter.sendSignup(IP, SAVED, SENT));
        }

        assertAllowed(() -> limiter.sendSignup("203.0.113.2", SAVED, SENT));
    }

    @Test
    @DisplayName("가입 코드가 몫을 다 써도 재설정 메일은 전체 상한까지 보낼 수 있다")
    void passwordResetHasReservedRoom() {
        MailSendLimiter limiter = limiter(10, 2, 3);
        limiter.sendSignup(IP, SAVED, SENT);
        limiter.sendSignup(IP, SAVED, SENT);

        assertLimited(() -> limiter.sendSignup("203.0.113.2", SAVED, SENT));
        assertAllowed(() -> limiter.sendPasswordReset("203.0.113.2", SAVED, SENT));
        assertLimited(() -> limiter.sendPasswordReset("203.0.113.3", SAVED, SENT));
    }

    @Test
    @DisplayName("보낸 지 24시간이 지난 메일만 빠진다. 자정이 지나도 다시 채우지 않는다")
    void slidingWindow() {
        MailSendLimiter limiter = limiter(2, 10, 10);
        limiter.sendSignup(IP, SAVED, SENT);
        clock.advance(Duration.ofHours(12));
        limiter.sendSignup(IP, SAVED, SENT);

        clock.advance(Duration.ofHours(12).minusMillis(1));
        assertLimited(() -> limiter.sendSignup(IP, SAVED, SENT));
        clock.advance(Duration.ofMillis(1));
        assertAllowed(() -> limiter.sendSignup(IP, SAVED, SENT));
        assertLimited(() -> limiter.sendSignup(IP, SAVED, SENT));
    }

    @ParameterizedTest
    @CsvSource({
        "2001:db8:1:2::1, 2001:db8:1:2:ffff::9, true",
        "2001:db8:1:2::1, 2001:db8:1:3::1, false",
        "::ffff:203.0.113.1, 203.0.113.1, true",
        "not-an-ip, also not an ip, true"
    })
    @DisplayName("IPv6 는 앞 64비트가 같으면 한 사람으로, IP 가 아닌 값은 모두 하나로 센다")
    void groupsAddresses(String first, String second, boolean same) {
        MailSendLimiter limiter = limiter(1, 10, 10);
        limiter.sendSignup(first, SAVED, SENT);

        if (same) {
            assertLimited(() -> limiter.sendSignup(second, SAVED, SENT));
        } else {
            assertAllowed(() -> limiter.sendSignup(second, SAVED, SENT));
        }
    }

    @Test
    @DisplayName("동시에 50번 보내도 상한까지만 통과한다")
    void concurrent() throws Exception {
        MailSendLimiter limiter = limiter(100, 7, 7);
        CountDownLatch start = new CountDownLatch(1);
        List<Future<Boolean>> results = new ArrayList<>();
        try (ExecutorService pool = Executors.newFixedThreadPool(50)) {
            for (int i = 0; i < 50; i++) {
                results.add(pool.submit(() -> {
                    start.await();
                    try {
                        limiter.sendSignup(IP, SAVED, SENT);
                        return true;
                    } catch (BusinessException e) {
                        return false;
                    }
                }));
            }
            start.countDown();
        }

        int passed = 0;
        for (Future<Boolean> result : results) {
            passed += result.get() ? 1 : 0;
        }
        assertThat(passed).isEqualTo(7);
    }

    @Test
    @DisplayName("기록은 24시간 뒤에 저절로 사라진다")
    void keysExpire() {
        limiter(5, 10, 10).sendSignup(IP, SAVED, SENT);

        Set<String> keys = redis.keys("auth:mail-limit:*");
        assertThat(keys).hasSize(2);
        for (String key : keys) {
            assertThat(redis.getExpire(key, TimeUnit.MILLISECONDS))
                    .isPositive()
                    .isLessThanOrEqualTo(MailSendLimiter.WINDOW.toMillis());
        }
    }

    @Test
    @DisplayName("상한을 채우면 로그를 한 번 남기고, IP 는 적지 않는다")
    void logsOnceWhenFull(CapturedOutput output) {
        MailSendLimiter limiter = limiter(3, 2, 4);
        limiter.sendSignup(IP, SAVED, SENT);
        assertThat(output).doesNotContain("닿았습니다");
        limiter.sendSignup(IP, SAVED, SENT);
        limiter.sendPasswordReset(IP, SAVED, SENT);
        for (int i = 0; i < 3; i++) {
            assertLimited(() -> limiter.sendPasswordReset(IP, SAVED, SENT));
        }
        limiter.sendPasswordReset("203.0.113.2", SAVED, SENT);

        assertThat(output)
                .containsOnlyOnce("가입 코드를 막고")
                .containsOnlyOnce("한 IP 의")
                .containsOnlyOnce("모든 인증 메일을 막습니다")
                .doesNotContain(IP);
    }

    @Test
    @DisplayName("메일 서버에 연결하거나 로그인하지 못하면 횟수를 쓰지 않는다")
    void neverSentIsNotCounted(CapturedOutput output) {
        MailSendLimiter limiter = limiter(1, 1, 1);
        JavaMailSenderImpl refused = new JavaMailSenderImpl();
        refused.setHost("127.0.0.1");
        refused.setPort(1);
        JavaMailSenderImpl unknownHost = new JavaMailSenderImpl();
        unknownHost.setHost("mail.invalid");
        unknownHost.getJavaMailProperties().setProperty("mail.smtp.connectiontimeout", "5000");

        assertFails(limiter, () -> refused.send(refused.createMimeMessage()));
        assertFails(limiter, () -> unknownHost.send(unknownHost.createMimeMessage()));
        assertFails(limiter, () -> {
            throw new MailAuthenticationException("비밀번호가 틀림");
        });

        assertFails(limiter, () -> {
            throw new MailPreparationException("메일을 만들지 못함");
        });

        assertThat(output).doesNotContain("닿았습니다");
        assertThat(redis.opsForZSet().zCard(MailSendLimiter.TOTAL_KEY)).isZero();
        assertAllowed(() -> limiter.sendSignup(IP, SAVED, SENT));
    }

    @Test
    @DisplayName("보냈을 수도 있는 실패는 횟수를 쓴다")
    void maybeSentIsCounted() {
        MailSendLimiter limiter = limiter(2, 2, 2);
        assertFails(limiter, () -> {
            throw new MailSendException(Map.of("메일", new MessagingException("응답을 읽다가 시간이 지남")));
        });
        assertFails(limiter, () -> {
            throw new MailSendException("보낸 뒤 연결을 닫지 못함", new MessagingException("연결 끊김"));
        });

        assertLimited(() -> limiter.sendSignup(IP, SAVED, SENT));
    }

    @Test
    @DisplayName("가입 코드를 저장하지 못하면 횟수를 쓰지 않아, 같은 IP 로 다시 받을 수 있다")
    void signupCodeNotSavedIsNotCounted() {
        EmailCodeRepository codes = mock(EmailCodeRepository.class);
        EmailSender emailSender = mock(EmailSender.class);
        when(codes.tryStartCooldown(anyString(), any())).thenReturn(true);
        doThrow(new QueryTimeoutException("Redis 가 늦음")).doNothing().when(codes).save(anyString(), anyString(), any());
        SignupService signup =
                new SignupService(mock(UserRepository.class), null, codes, emailSender, limiter(1, 1, 1), null, null);

        assertThatThrownBy(() -> signup.sendEmailCode("a@example.com", IP)).isInstanceOf(QueryTimeoutException.class);
        verifyNoInteractions(emailSender);
        assertThat(redis.opsForZSet().zCard(MailSendLimiter.TOTAL_KEY)).isZero();

        assertAllowed(() -> signup.sendEmailCode("a@example.com", IP));
        verify(emailSender).sendSignupCode(eq("a@example.com"), anyString(), any());
        assertLimited(() -> signup.sendEmailCode("a@example.com", IP));
    }

    @Test
    @DisplayName("재설정 토큰을 저장하지 못하면 횟수를 쓰지 않아, 같은 IP 로 다시 받을 수 있다")
    void resetTokenNotSavedIsNotCounted() {
        User user = User.withPassword("a@example.com", "지원", "{noop}Abcd123!");
        ReflectionTestUtils.setField(user, "id", 1L);
        UserRepository users = mock(UserRepository.class);
        when(users.findByEmail("a@example.com")).thenReturn(Optional.of(user));
        PasswordResetTokenRepository tokens = mock(PasswordResetTokenRepository.class);
        EmailSender emailSender = mock(EmailSender.class);
        when(tokens.tryStartCooldown(anyLong(), any())).thenReturn(true);
        doThrow(new QueryTimeoutException("Redis 가 늦음"))
                .doNothing()
                .when(tokens)
                .save(anyString(), anyLong(), any());
        PasswordResetService reset = new PasswordResetService(
                users, tokens, null, emailSender, limiter(1, 1, 1), null, "http://localhost:3000");

        assertThatThrownBy(() -> reset.sendResetLink("a@example.com", IP)).isInstanceOf(QueryTimeoutException.class);
        verifyNoInteractions(emailSender);
        assertThat(redis.opsForZSet().zCard(MailSendLimiter.TOTAL_KEY)).isZero();

        assertAllowed(() -> reset.sendResetLink("a@example.com", IP));
        verify(emailSender).sendPasswordResetLink(eq("a@example.com"), anyString(), any());
        assertLimited(() -> reset.sendResetLink("a@example.com", IP));
    }

    @Test
    @DisplayName("Redis 가 세는 답도 되돌리는 답도 늦어도, 전체와 IP 횟수를 모두 되돌린다")
    void countedButTimedOutIsNotCounted() {
        StringRedisTemplate slow = spy(redis);
        Answer<Object> lateReply = call -> {
            call.callRealMethod();
            throw new QueryTimeoutException("답이 늦음");
        };
        doAnswer(lateReply).when(slow).execute(any(RedisScript.class), anyList(), any(Object[].class));
        MailSendLimiter limiter = new MailSendLimiter(slow, new MailLimitProperties(1, 1, 1), clock);
        Runnable neverCalled = mock(Runnable.class);

        assertThatThrownBy(() -> limiter.sendSignup(IP, neverCalled, neverCalled))
                .isInstanceOf(QueryTimeoutException.class);

        verifyNoInteractions(neverCalled);
        assertThat(redis.keys("auth:mail-limit:*")).isEmpty();
        assertAllowed(() -> limiter(1, 1, 1).sendSignup(IP, SAVED, SENT));
    }

    @ParameterizedTest
    @ValueSource(strings = {"0,1,1", "1,0,1", "1,3,2"})
    @DisplayName("상한이 0 이거나 가입 몫이 전체보다 크면 앱이 켜지지 않는다")
    void invalidLimits(String values) {
        String[] v = values.split(",");
        assertThatThrownBy(() ->
                        new MailLimitProperties(Integer.parseInt(v[0]), Integer.parseInt(v[1]), Integer.parseInt(v[2])))
                .isInstanceOf(IllegalArgumentException.class);
    }

    private MailSendLimiter limiter(int perIp, int signup, int total) {
        return new MailSendLimiter(redis, new MailLimitProperties(perIp, signup, total), clock);
    }

    private static void assertFails(MailSendLimiter limiter, Runnable send) {
        assertThatThrownBy(() -> limiter.sendSignup(IP, SAVED, send)).isInstanceOf(MailException.class);
    }

    private static void assertLimited(Runnable take) {
        assertThatThrownBy(take::run).isInstanceOf(BusinessException.class).hasMessageContaining("인증 메일을 더 보낼 수 없어요");
    }

    private static void assertAllowed(Runnable take) {
        assertThatCode(take::run).doesNotThrowAnyException();
    }

    private static final class MovableClock extends Clock {

        private Instant now = Instant.parse("2026-12-26T05:00:00Z");

        void advance(Duration duration) {
            now = now.plus(duration);
        }

        @Override
        public Instant instant() {
            return now;
        }

        @Override
        public ZoneId getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(ZoneId zone) {
            return this;
        }
    }
}
