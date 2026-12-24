package com.back.domain.posting.crawl;

import java.io.IOException;
import java.time.Duration;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.locks.ReentrantLock;
import java.util.function.LongSupplier;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

/**
 * 같은 호스트에는 한 번에 하나씩, 간격을 두고 요청하게 한다. 수집기가 달라도 호스트가 같으면 함께 센다.
 *
 * <p>간격은 앞 요청을 시작한 때부터 잰다. 응답을 다 받기 전에는 다음 요청을 시작하지 않는다.
 */
@Component
public class RequestThrottle {

    @FunctionalInterface
    public interface Sleeper {
        void sleep(Duration duration) throws InterruptedException;
    }

    /** 차례가 오면 실행할 요청. */
    @FunctionalInterface
    public interface Request<T> {
        T send() throws IOException, InterruptedException;
    }

    // 쉬는 호스트를 지우기 전에 적어도 남겨 두는 시간. 다음 요청의 간격이 앞 요청보다 길 수 있다.
    private static final Duration RETENTION = Duration.ofMinutes(1);

    /** 호스트 하나의 상태. users 는 지도의 compute 안에서, 나머지는 lock 을 잡은 동안 쓴다. */
    private static final class Host {
        private final ReentrantLock lock = new ReentrantLock();
        private Long lastStart;
        private Duration interval = Duration.ZERO;
        // 요청 중이거나 기다리는 수. 0 일 때만 지운다.
        private int users;

        private boolean idle(long now) {
            Duration kept = interval.compareTo(RETENTION) > 0 ? interval : RETENTION;
            return users == 0 && (lastStart == null || now - lastStart > kept.toNanos());
        }
    }

    private final LongSupplier nanoTime;
    private final Sleeper sleeper;
    private final Map<String, Host> hosts = new ConcurrentHashMap<>();

    @Autowired
    public RequestThrottle() {
        this(System::nanoTime, Thread::sleep);
    }

    RequestThrottle(LongSupplier nanoTime, Sleeper sleeper) {
        this.nanoTime = nanoTime;
        this.sleeper = sleeper;
    }

    public <T> T execute(String name, Duration interval, Request<T> request) throws IOException, InterruptedException {
        forgetIdleHosts();
        String key = name.toLowerCase(Locale.ROOT);
        Host host = hosts.compute(key, (k, found) -> {
            Host used = found == null ? new Host() : found;
            used.users++;
            return used;
        });
        try {
            return send(host, interval, request);
        } finally {
            hosts.computeIfPresent(key, (k, used) -> {
                used.users--;
                return used;
            });
        }
    }

    private <T> T send(Host host, Duration interval, Request<T> request) throws IOException, InterruptedException {
        host.lock.lockInterruptibly();
        try {
            if (host.lastStart != null) {
                Duration wait = interval.minusNanos(nanoTime.getAsLong() - host.lastStart);
                if (wait.isPositive()) {
                    sleeper.sleep(wait);
                }
            }
            host.lastStart = nanoTime.getAsLong();
            host.interval = interval;
            return request.send();
        } finally {
            host.lock.unlock();
        }
    }

    private void forgetIdleHosts() {
        long now = nanoTime.getAsLong();
        for (String key : hosts.keySet()) {
            hosts.computeIfPresent(key, (k, host) -> host.idle(now) ? null : host);
        }
    }

    int size() {
        return hosts.size();
    }
}
