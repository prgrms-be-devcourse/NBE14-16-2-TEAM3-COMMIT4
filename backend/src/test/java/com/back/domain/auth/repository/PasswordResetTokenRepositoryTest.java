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

/** 비밀번호 재설정 토큰을 실제 Redis 로 확인한다. 테스트끼리 Redis 를 함께 쓰므로 테스트마다 다른 사용자 ID 를 쓴다. */
@IntegrationTest
class PasswordResetTokenRepositoryTest {

    private static final Duration TTL = Duration.ofMinutes(30);

    @Autowired
    private PasswordResetTokenRepository repository;

    @Autowired
    private StringRedisTemplate redis;

    @Test
    @DisplayName("저장하면 30분 뒤에 사라지고, 토큰 그대로가 아니라 해시를 키로 쓴다")
    void saveSetsTtl() {
        repository.save("ttl-token", 901L, TTL);

        Long ttl = redis.getExpire(PasswordResetTokenRepository.tokenKey("ttl-token"), TimeUnit.SECONDS);
        assertThat(ttl).isBetween(TTL.toSeconds() - 5, TTL.toSeconds());
        assertThat(redis.hasKey("auth:password-reset:ttl-token")).isFalse();
    }

    @Test
    @DisplayName("새 토큰을 저장만 하면 이전 토큰도 쓸 수 있고, 최근 것으로 바꾸면 이전 토큰은 쓸 수 없다")
    void newTokenInvalidatesPrevious() {
        repository.save("old-token", 902L, TTL);
        repository.replacePrevious("old-token", 902L, TTL);
        repository.save("new-token", 902L, TTL);
        assertThat(redis.hasKey(PasswordResetTokenRepository.tokenKey("old-token")))
                .isTrue();

        repository.replacePrevious("new-token", 902L, TTL);

        assertThat(repository.consume("old-token")).isEmpty();
        assertThat(repository.consume("new-token")).contains(902L);
    }

    @Test
    @DisplayName("다른 사용자의 토큰은 건드리지 않는다")
    void otherUsersTokenStays() {
        repository.save("user-a-token", 903L, TTL);
        repository.save("user-b-token", 904L, TTL);
        repository.replacePrevious("user-a-token", 903L, TTL);
        repository.replacePrevious("user-b-token", 904L, TTL);

        assertThat(repository.consume("user-a-token")).contains(903L);
        assertThat(repository.consume("user-b-token")).contains(904L);
    }

    @Test
    @DisplayName("쓰면 토큰과 사용자 표시가 함께 지워진다")
    void consumeDeletesBoth() {
        repository.save("used-token", 905L, TTL);
        repository.replacePrevious("used-token", 905L, TTL);
        assertThat(redis.hasKey("auth:password-reset-user:905")).isTrue();

        assertThat(repository.consume("used-token")).contains(905L);
        assertThat(repository.consume("used-token")).isEmpty();
        assertThat(redis.hasKey("auth:password-reset-user:905")).isFalse();
    }

    @Test
    @DisplayName("같은 토큰을 동시에 열 번 써도 한 번만 통과한다")
    void concurrentConsume() throws Exception {
        repository.save("race-token", 906L, TTL);
        CountDownLatch start = new CountDownLatch(1);

        try (ExecutorService executor = Executors.newFixedThreadPool(10)) {
            List<Future<Optional<Long>>> results = IntStream.range(0, 10)
                    .mapToObj(i -> executor.submit(() -> {
                        start.await();
                        return repository.consume("race-token");
                    }))
                    .toList();
            start.countDown();

            int succeeded = 0;
            for (Future<Optional<Long>> result : results) {
                if (result.get(5, TimeUnit.SECONDS).isPresent()) {
                    succeeded++;
                }
            }
            assertThat(succeeded).isEqualTo(1);
        }
    }

    @Test
    @DisplayName("다시 보내기 대기는 한 번만 걸린다")
    void cooldown() {
        assertThat(repository.tryStartCooldown(907L, Duration.ofMinutes(1))).isTrue();
        assertThat(repository.tryStartCooldown(907L, Duration.ofMinutes(1))).isFalse();
    }
}
