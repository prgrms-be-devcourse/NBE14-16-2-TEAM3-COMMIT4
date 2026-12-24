package com.back.domain.posting.crawl;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class RequestThrottleTest {

    private static final Duration INTERVAL = Duration.ofSeconds(3);

    private long now;
    private final List<Duration> slept = new ArrayList<>();
    private final RequestThrottle throttle = new RequestThrottle(() -> now, slept::add);

    private void request(String host) throws Exception {
        throttle.execute(host, INTERVAL, () -> null);
    }

    @Test
    @DisplayName("대소문자만 다른 호스트는 같은 호스트다")
    void ignoresCase() throws Exception {
        request("jobs.example");
        request("Jobs.EXAMPLE");

        assertThat(slept).containsExactly(INTERVAL);
        assertThat(throttle.size()).isOne();
    }

    @Test
    @DisplayName("간격이 지나고 쉬는 호스트는 지운다. 얼마 전에 부른 호스트는 남긴다")
    void forgetsIdleHosts() throws Exception {
        request("a.example");
        now += Duration.ofSeconds(10).toNanos();
        request("b.example");
        assertThat(throttle.size()).isEqualTo(2);

        now += Duration.ofMinutes(2).toNanos();
        request("c.example");

        assertThat(throttle.size()).isOne();
    }

    @Test
    @DisplayName("간격이 긴 호스트는 그 간격이 지날 때까지 남긴다")
    void keepsLongInterval() throws Exception {
        throttle.execute("slow.example", Duration.ofMinutes(5), () -> null);
        now += Duration.ofMinutes(2).toNanos();
        request("b.example");

        assertThat(throttle.size()).isEqualTo(2);
    }

    @Test
    @DisplayName("요청 중인 호스트는 오래 걸려도 지우지 않는다")
    void keepsBusyHost() throws Exception {
        throttle.execute("a.example", INTERVAL, () -> {
            now += Duration.ofMinutes(2).toNanos();
            try {
                request("b.example");
            } catch (Exception e) {
                throw new IllegalStateException(e);
            }
            assertThat(throttle.size()).isEqualTo(2);
            return null;
        });
    }
}
