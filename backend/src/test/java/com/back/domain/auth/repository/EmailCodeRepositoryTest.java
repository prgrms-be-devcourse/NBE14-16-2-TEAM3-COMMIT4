package com.back.domain.auth.repository;

import static org.assertj.core.api.Assertions.assertThat;

import com.back.domain.auth.repository.EmailCodeRepository.VerifyResult;
import com.back.support.IntegrationTest;
import java.time.Duration;
import java.util.List;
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

/** 가입 인증 코드의 저장, 확인, 횟수 제한을 실제 Redis 로 확인한다. 테스트마다 다른 이메일을 쓴다. */
@IntegrationTest
class EmailCodeRepositoryTest {

    private static final Duration TTL = Duration.ofMinutes(10);
    private static final int MAX_ATTEMPTS = 5;

    @Autowired
    private EmailCodeRepository emailCodeRepository;

    @Autowired
    private StringRedisTemplate redis;

    @Test
    @DisplayName("저장하면 유효 시간이 함께 걸린다")
    void saveSetsTtl() {
        String email = "ttl@example.com";
        emailCodeRepository.save(email, "123456", TTL);

        long ttl = redis.getExpire("auth:email-code:" + email, TimeUnit.MILLISECONDS);
        assertThat(ttl).isPositive().isLessThanOrEqualTo(TTL.toMillis());
    }

    @Test
    @DisplayName("맞혀도 코드를 지우지 않는다. 지우는 것은 가입이 끝난 뒤다")
    void matchKeepsCode() {
        String email = "match@example.com";
        emailCodeRepository.save(email, "123456", TTL);

        assertThat(emailCodeRepository.verify(email, "123456", MAX_ATTEMPTS)).isEqualTo(VerifyResult.MATCH);
        assertThat(emailCodeRepository.verify(email, "123456", MAX_ATTEMPTS)).isEqualTo(VerifyResult.MATCH);

        emailCodeRepository.delete(email);
        assertThat(emailCodeRepository.verify(email, "123456", MAX_ATTEMPTS)).isEqualTo(VerifyResult.EXPIRED);
    }

    @Test
    @DisplayName("틀린 코드를 동시에 100번 보내도 4번만 틀림이고 나머지는 무효다")
    void concurrentWrongCodes() throws Exception {
        String email = "brute@example.com";
        emailCodeRepository.save(email, "123456", TTL);
        CountDownLatch start = new CountDownLatch(1);

        List<VerifyResult> results;
        try (ExecutorService executor = Executors.newFixedThreadPool(16)) {
            List<Future<VerifyResult>> futures = IntStream.range(0, 100)
                    .mapToObj(i -> executor.submit(() -> {
                        start.await();
                        return emailCodeRepository.verify(email, "000000", MAX_ATTEMPTS);
                    }))
                    .toList();
            start.countDown();
            results = futures.stream()
                    .map(future -> {
                        try {
                            return future.get(10, TimeUnit.SECONDS);
                        } catch (Exception e) {
                            throw new IllegalStateException(e);
                        }
                    })
                    .toList();
        }

        assertThat(results).filteredOn(VerifyResult.MISMATCH::equals).hasSize(MAX_ATTEMPTS - 1);
        assertThat(results).filteredOn(VerifyResult.EXPIRED::equals).hasSize(100 - (MAX_ATTEMPTS - 1));
        // 다섯 번째로 틀릴 때 코드가 지워져, 맞는 코드도 더는 쓸 수 없다.
        assertThat(emailCodeRepository.verify(email, "123456", MAX_ATTEMPTS)).isEqualTo(VerifyResult.EXPIRED);
    }
}
