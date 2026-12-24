package com.back.domain.posting.crawl;

import java.io.IOException;
import java.time.Duration;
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

    /** 호스트 하나의 상태. lock 을 잡은 동안만 읽고 쓴다. */
    private static final class Host {
        private final ReentrantLock lock = new ReentrantLock();
        private Long lastStart;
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
        Host host = hosts.computeIfAbsent(name, key -> new Host());
        host.lock.lockInterruptibly();
        try {
            if (host.lastStart != null) {
                Duration wait = interval.minusNanos(nanoTime.getAsLong() - host.lastStart);
                if (wait.isPositive()) {
                    sleeper.sleep(wait);
                }
            }
            host.lastStart = nanoTime.getAsLong();
            return request.send();
        } finally {
            host.lock.unlock();
        }
    }
}
