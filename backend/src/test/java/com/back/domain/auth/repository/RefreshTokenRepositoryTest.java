package com.back.domain.auth.repository;

import static org.assertj.core.api.Assertions.assertThat;

import com.back.domain.auth.repository.RefreshTokenRepository.RefreshSession;
import com.back.support.IntegrationTest;
import java.time.Duration;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.stream.IntStream;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.redis.core.StringRedisTemplate;

/** Refresh 토큰을 쓴 뒤 잠깐 더 받아 주는 규칙을 실제 Redis 로 확인한다. */
@IntegrationTest
class RefreshTokenRepositoryTest {

    private static final Duration TTL = Duration.ofDays(14);
    private static final Duration GRACE = Duration.ofSeconds(10);

    private static final String STAMP = "stamp";

    @Autowired
    private RefreshTokenRepository refreshTokenRepository;

    @Autowired
    private StringRedisTemplate redis;

    @Test
    @DisplayName("같은 토큰을 동시에 네 번 써도 모두 사용자를 찾는다")
    void concurrentRotate() throws Exception {
        refreshTokenRepository.save("shared-token", 41L, STAMP, TTL);
        CountDownLatch start = new CountDownLatch(1);

        try (ExecutorService executor = Executors.newFixedThreadPool(4)) {
            List<Future<Optional<RefreshSession>>> results = IntStream.range(0, 4)
                    .mapToObj(i -> executor.submit(() -> {
                        start.await();
                        return refreshTokenRepository.rotate("shared-token", "shared-token-new" + i, TTL, GRACE);
                    }))
                    .toList();
            start.countDown();

            for (Future<Optional<RefreshSession>> result : results) {
                assertThat(result.get(5, TimeUnit.SECONDS)).contains(new RefreshSession(41L, STAMP));
            }
        }
    }

    @Test
    @DisplayName("쓰면 남은 시간이 유예 시간으로 줄고, 다시 써도 늘어나지 않는다")
    void graceShortensButNeverExtends() throws Exception {
        refreshTokenRepository.save("grace-token", 42L, STAMP, TTL);
        String key = RefreshTokenRepository.tokenKey("grace-token");

        refreshTokenRepository.rotate("grace-token", "grace-token-new2", TTL, GRACE);
        long afterFirst = redis.getExpire(key, TimeUnit.MILLISECONDS);
        assertThat(afterFirst).isPositive().isLessThanOrEqualTo(GRACE.toMillis());

        Thread.sleep(50);
        refreshTokenRepository.rotate("grace-token", "grace-token-new3", TTL, GRACE);
        assertThat(redis.getExpire(key, TimeUnit.MILLISECONDS)).isLessThan(afterFirst);
    }

    @Test
    @DisplayName("유예 시간이 지나면 쓸 수 없다")
    void expiresAfterGrace() throws Exception {
        refreshTokenRepository.save("short-token", 43L, STAMP, TTL);

        assertThat(refreshTokenRepository.rotate("short-token", "short-token-new4", TTL, Duration.ofMillis(200)))
                .contains(new RefreshSession(43L, STAMP));
        Thread.sleep(400);

        assertThat(refreshTokenRepository.rotate("short-token", "short-token-new5", TTL, GRACE))
                .isEmpty();
    }

    @Test
    @DisplayName("새 토큰도 모두 로그아웃에 들어가고, 모두 로그아웃한 뒤에는 쓰던 토큰으로 새 토큰을 만들 수 없다")
    void deleteAllCoversRotatedTokens() {
        refreshTokenRepository.save("before-token", 45L, STAMP, TTL);
        refreshTokenRepository.rotate("before-token", "after-token", TTL, GRACE);

        refreshTokenRepository.deleteAllByUserId(45L);

        assertThat(refreshTokenRepository.rotate("before-token", "late-token", TTL, GRACE))
                .isEmpty();
        assertThat(refreshTokenRepository.consume("after-token")).isEmpty();
        assertThat(refreshTokenRepository.consume("late-token")).isEmpty();
    }

    @Test
    @DisplayName("로그아웃용 consume 은 바로 지운다")
    void consumeDeletesImmediately() {
        refreshTokenRepository.save("logout-token", 44L, STAMP, TTL);

        assertThat(refreshTokenRepository.consume("logout-token")).contains(44L);
        assertThat(refreshTokenRepository.rotate("logout-token", "logout-token-new6", TTL, GRACE))
                .isEmpty();
    }

    @Test
    @DisplayName("새 토큰으로 바꿔도 처음 만들 때의 비밀번호 표식이 그대로 따라간다")
    void rotateKeepsPasswordStamp() {
        refreshTokenRepository.save("first-token", 46L, STAMP, TTL);
        refreshTokenRepository.rotate("first-token", "second-token", TTL, GRACE);

        assertThat(refreshTokenRepository.rotate("second-token", "third-token", TTL, GRACE))
                .contains(new RefreshSession(46L, STAMP));
    }
}
