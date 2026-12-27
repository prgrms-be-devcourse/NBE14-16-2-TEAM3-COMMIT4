package com.back.domain.auth.service;

import com.back.domain.auth.config.MailLimitProperties;
import com.back.global.exception.BusinessException;
import com.back.global.exception.ErrorCode;
import java.net.Inet6Address;
import java.net.InetAddress;
import java.time.Clock;
import java.time.Duration;
import java.util.Arrays;
import java.util.HexFormat;
import java.util.List;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.RedisScript;
import org.springframework.mail.MailAuthenticationException;
import org.springframework.mail.MailException;
import org.springframework.mail.MailPreparationException;
import org.springframework.mail.MailSendException;
import org.springframework.stereotype.Component;

/**
 * 인증 메일을 IP 별, 서버 전체의 최근 24시간 횟수 안에서만 보낸다.
 *
 * <p>날짜가 아니라 최근 24시간으로 센다. 날짜로 세면 자정 앞뒤로 상한의 두 배가 나가 Gmail 의 24시간 한도를 넘을 수 있다.
 *
 * <p>횟수를 세거나 코드, 토큰을 저장하다 실패했거나, 메일 서버에 연결하거나 로그인하지 못한 것처럼 나가지 않은 것이 확실할 때만 횟수를 되돌린다. 그 밖의 실패는 메일이 나갔을 수 있어
 * 그대로 센다.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class MailSendLimiter {

    static final Duration WINDOW = Duration.ofHours(24);
    static final String TOTAL_KEY = "auth:mail-limit:total";
    static final String IP_KEY_PREFIX = "auth:mail-limit:ip:";

    private static final int IPV6_NETWORK_BYTES = 8;

    /** 스프링의 JavaMailSenderImpl 이 메일 서버에 연결하지 못했을 때만 쓰는 문구. */
    private static final String CONNECTION_FAILED = "Mail server connection failed";

    /**
     * KEYS 전체, IP. ARGV 지금(밀리초), 24시간(밀리초), 이번 메일의 id, 전체 상한, IP 상한.
     *
     * <p>보낸 시각을 모아 두고 오래된 것을 지운 뒤 센다. 하나라도 상한이면 아무것도 올리지 않고 빈 목록을, 아니면 둘 다 올리고 올린 뒤의 수를 준다.
     * 막힌 요청이 전체 횟수를 쓰지 않는다.
     */
    @SuppressWarnings("rawtypes")
    private static final RedisScript<List> TAKE = RedisScript.of("""
            local counts = {}
            for i = 1, 2 do
                redis.call('ZREMRANGEBYSCORE', KEYS[i], '-inf', tonumber(ARGV[1]) - tonumber(ARGV[2]))
                counts[i] = redis.call('ZCARD', KEYS[i])
                if counts[i] >= tonumber(ARGV[3 + i]) then
                    return {}
                end
            end
            for i = 1, 2 do
                redis.call('ZADD', KEYS[i], ARGV[1], ARGV[3])
                redis.call('PEXPIRE', KEYS[i], ARGV[2])
                counts[i] = counts[i] + 1
            end
            return counts
            """, List.class);

    /** KEYS 전체, IP. ARGV 메일의 id. 나눠 보내면 첫 답이 늦을 때 IP 횟수가 남으므로 한 번에 지운다. */
    private static final RedisScript<Long> GIVE_BACK = RedisScript.of("""
            return redis.call('ZREM', KEYS[1], ARGV[1]) + redis.call('ZREM', KEYS[2], ARGV[1])
            """, Long.class);

    private final StringRedisTemplate redis;
    private final MailLimitProperties limits;
    private final Clock clock;

    /**
     * 가입 코드를 저장하고({@code save}) 한 통을 보낸다({@code send}). 상한이면 둘 다 부르지 않고 {@link
     * ErrorCode#MAIL_LIMIT_EXCEEDED}.
     */
    void sendSignup(String clientIp, Runnable save, Runnable send) {
        send(clientIp, limits.signup(), save, send);
    }

    /**
     * 재설정 토큰을 저장하고({@code save}) 메일 한 통을 보낸다({@code send}). 상한이면 둘 다 부르지 않고 {@link
     * ErrorCode#MAIL_LIMIT_EXCEEDED}.
     */
    void sendPasswordReset(String clientIp, Runnable save, Runnable send) {
        send(clientIp, limits.total(), save, send);
    }

    private void send(String clientIp, int totalLimit, Runnable save, Runnable send) {
        List<String> keys = List.of(TOTAL_KEY, IP_KEY_PREFIX + network(clientIp));
        String mailId = UUID.randomUUID().toString();
        List<?> counts = take(keys, mailId, totalLimit);
        try {
            save.run();
        } catch (RuntimeException e) {
            // 메일을 보내기 전이라 어떤 오류든 나가지 않았다.
            giveBack(keys, mailId);
            throw e;
        }
        try {
            send.run();
        } catch (MailException e) {
            if (isNeverSent(e)) {
                giveBack(keys, mailId);
            } else {
                warnIfFull(counts);
            }
            throw e;
        }
        warnIfFull(counts);
    }

    /**
     * 메일이 나가지 않은 것이 확실한지. {@link MailSendException} 은 메일을 보낸 뒤 연결을 닫다가도 나므로 문구까지 본다.
     */
    private static boolean isNeverSent(MailException e) {
        return e instanceof MailAuthenticationException
                || e instanceof MailPreparationException
                || (e instanceof MailSendException
                        && String.valueOf(e.getMessage()).startsWith(CONNECTION_FAILED));
    }

    private void giveBack(List<String> keys, String mailId) {
        try {
            redis.execute(GIVE_BACK, keys, mailId);
        } catch (RuntimeException e) {
            // 메일을 못 보낸 원래 오류를 가리지 않는다.
            log.warn("보내지 못한 인증 메일의 횟수를 되돌리지 못했습니다. error={}", e.getClass().getName());
        }
    }

    private List<?> take(List<String> keys, String mailId, int totalLimit) {
        List<?> counts;
        try {
            counts = redis.execute(
                    TAKE,
                    keys,
                    Long.toString(clock.millis()),
                    Long.toString(WINDOW.toMillis()),
                    mailId,
                    Integer.toString(totalLimit),
                    Integer.toString(limits.perIp()));
        } catch (RuntimeException e) {
            // 답만 늦었고 Redis 는 이미 셌을 수 있다.
            giveBack(keys, mailId);
            throw e;
        }
        if (counts.isEmpty()) {
            throw new BusinessException(ErrorCode.MAIL_LIMIT_EXCEEDED);
        }
        return counts;
    }

    /** 막힌 요청마다 남기면 로그가 넘치므로 상한을 채운 메일에서 한 번 남긴다. IP 는 개인정보라 적지 않는다. */
    private void warnIfFull(List<?> counts) {
        int total = ((Number) counts.get(0)).intValue();
        int ip = ((Number) counts.get(1)).intValue();
        if (total == limits.total()) {
            log.warn("최근 24시간 인증 메일이 전체 상한 {}통에 닿았습니다. 모든 인증 메일을 막습니다.", total);
        } else if (total == limits.signup()) {
            log.warn("최근 24시간 인증 메일이 {}통에 닿았습니다. 가입 코드를 막고 비밀번호 재설정만 보냅니다.", total);
        }
        if (ip == limits.perIp()) {
            log.warn("한 IP 의 최근 24시간 인증 메일이 상한 {}통에 닿았습니다. 자주 보이면 프록시 뒤에서 IP 를 제대로 읽는지 확인해 주세요.", ip);
        }
    }

    /** IPv6 는 한 사람이 앞 64비트가 같은 주소를 마음대로 바꿔 쓸 수 있어 앞 64비트로 묶는다. */
    private static String network(String clientIp) {
        InetAddress address;
        try {
            address = InetAddress.ofLiteral(clientIp);
        } catch (IllegalArgumentException e) {
            // 프록시가 IP 가 아닌 값을 넘긴 경우. 값마다 따로 세면 값을 바꿔 피할 수 있어 하나로 묶는다.
            return "unknown";
        }
        if (address instanceof Inet6Address) {
            return HexFormat.of().formatHex(Arrays.copyOf(address.getAddress(), IPV6_NETWORK_BYTES));
        }
        return address.getHostAddress();
    }
}
