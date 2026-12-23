package com.back.domain.posting.crawl;

import java.util.stream.Stream;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;

/** 서버를 켤 때 내려 달라고 한 회사의 공고를 내린다. 수집 설정과 상관없이 돌고, 수집보다 먼저 돈다. */
@Slf4j
@Component
@Order(Ordered.HIGHEST_PRECEDENCE)
@RequiredArgsConstructor
public class TakedownRunner implements ApplicationRunner {

    private final CrawlProperties properties;
    private final TakedownService takedownService;

    @Override
    public void run(ApplicationArguments args) {
        Stream.concat(properties.blockedCompanies().stream(), properties.nameHiddenCompanies().stream())
                .map(String::strip)
                .filter(name -> !name.isEmpty())
                .distinct()
                .forEach(name -> {
                    TakedownService.Result result = takedownService.takeDown(name, properties.hidesName(name));
                    log.info("회사 요청 내림 처리 deleted={} cleared={}", result.deleted(), result.cleared());
                });
    }
}
