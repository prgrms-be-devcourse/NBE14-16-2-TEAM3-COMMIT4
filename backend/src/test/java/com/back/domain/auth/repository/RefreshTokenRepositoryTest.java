package com.back.domain.auth.repository;

import static org.assertj.core.api.Assertions.assertThat;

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

    @Autowired
    private RefreshTokenRepository refreshTokenRepository;

    @Autowired
    private StringRedisTemplate redis;

    @Test
    @DisplayName("같은 토큰을 동시에 네 번 써도 모두 사용자를 찾는다")
    void concurrentConsumeWithGrace() throws Exception {
        refreshTokenRepository.save("shared-token", 41L, TTL);
        CountDownLatch start = new CountDownLatch(1);

        try (ExecutorService executor = Executors.newFixedThreadPool(4)) {
            List<Future<Optional<Long>>> results = IntStream.range(0, 4)
                    .mapToObj(i -> executor.submit(() -> {
                        start.await();
                        return refreshTokenRepository.consumeWithGrace("shared-token", GRACE);
                    }))
                    .toList();
            start.countDown();

            for (Future<Optional<Long>> result : results) {
                assertThat(result.get(5, TimeUnit.SECONDS)).contains(41L);
            }
        }
    }

    @Test
    @DisplayName("쓰면 남은 시간이 유예 시간으로 줄고, 다시 써도 늘어나지 않는다")
    void graceShortensButNeverExtends() throws Exception {
        refreshTokenRepository.save("grace-token", 42L, TTL);
        String key = RefreshTokenRepository.tokenKey("grace-token");

        refreshTokenRepository.consumeWithGrace("grace-token", GRACE);
        long afterFirst = redis.getExpire(key, TimeUnit.MILLISECONDS);
        assertThat(afterFirst).isPositive().isLessThanOrEqualTo(GRACE.toMillis());

        Thread.sleep(50);
        refreshTokenRepository.consumeWithGrace("grace-token", GRACE);
        assertThat(redis.getExpire(key, TimeUnit.MILLISECONDS)).isLessThan(afterFirst);
    }

    @Test
    @DisplayName("유예 시간이 지나면 쓸 수 없다")
    void expiresAfterGrace() throws Exception {
        refreshTokenRepository.save("short-token", 43L, TTL);

        assertThat(refreshTokenRepository.consumeWithGrace("short-token", Duration.ofMillis(200)))
                .contains(43L);
        Thread.sleep(400);

        assertThat(refreshTokenRepository.consumeWithGrace("short-token", GRACE))
                .isEmpty();
    }

    @Test
    @DisplayName("로그아웃용 consume 은 바로 지운다")
    void consumeDeletesImmediately() {
        refreshTokenRepository.save("logout-token", 44L, TTL);

        assertThat(refreshTokenRepository.consume("logout-token")).contains(44L);
        assertThat(refreshTokenRepository.consumeWithGrace("logout-token", GRACE))
                .isEmpty();
    }
}
