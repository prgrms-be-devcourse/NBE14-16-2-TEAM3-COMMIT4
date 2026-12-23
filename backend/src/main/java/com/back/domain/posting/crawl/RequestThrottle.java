package com.back.domain.posting.crawl;

import java.time.Duration;
import java.util.HashMap;
import java.util.Map;
import java.util.function.LongSupplier;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

/** 같은 호스트에 너무 자주 요청하지 않게 기다린다. 수집기가 달라도 호스트가 같으면 함께 센다. */
@Component
public class RequestThrottle {

    @FunctionalInterface
    public interface Sleeper {
        void sleep(Duration duration) throws InterruptedException;
    }

    private final LongSupplier nanoTime;
    private final Sleeper sleeper;
    private final Map<String, Long> lastRequest = new HashMap<>();

    @Autowired
    public RequestThrottle() {
        this(System::nanoTime, Thread::sleep);
    }

    RequestThrottle(LongSupplier nanoTime, Sleeper sleeper) {
        this.nanoTime = nanoTime;
        this.sleeper = sleeper;
    }

    public synchronized void await(String host, Duration interval) throws InterruptedException {
        Long last = lastRequest.get(host);
        if (last != null) {
            Duration wait = interval.minusNanos(nanoTime.getAsLong() - last);
            if (wait.isPositive()) {
                sleeper.sleep(wait);
            }
        }
        lastRequest.put(host, nanoTime.getAsLong());
    }
}
