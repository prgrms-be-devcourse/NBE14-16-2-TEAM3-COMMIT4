package com.back.domain.posting.service;

import io.micrometer.core.instrument.MeterRegistry;
import java.time.Duration;
import java.util.Locale;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

/** 가져오기 숫자. 이름표는 단계, 결과, 실패 까닭뿐이다. 주소, 회사, 사용자 값은 넣지 않는다. */
@Slf4j
@Component
@RequiredArgsConstructor
class PostingImportMetrics {

    private final MeterRegistry registry;

    void count(String step, String result, String reason) {
        record(() -> registry.counter(
                        "posting.import", "step", step, "result", result, "reason", reason.toLowerCase(Locale.ROOT))
                .increment());
    }

    void fetched(String result, long startedNanos) {
        record(() -> registry.timer("posting.import.fetch", "result", result)
                .record(Duration.ofNanos(System.nanoTime() - startedNanos)));
    }

    // 숫자는 곁가지다. 남기지 못해도 요청의 결과를 바꾸지 않는다.
    private static void record(Runnable meter) {
        try {
            meter.run();
        } catch (RuntimeException e) {
            log.warn("가져오기 숫자를 남기지 못함 error={}", e.getClass().getName());
        }
    }
}
