package com.back.domain.posting.crawl;

import java.util.List;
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
        List<String> names = Stream.concat(
                        properties.blockedCompanies().stream(), properties.nameHiddenCompanies().stream())
                .map(String::strip)
                .filter(name -> !name.isEmpty())
                .distinct()
                .toList();
        for (int i = 0; i < names.size(); i++) {
            String name = names.get(i);
            TakedownService.Result result = takedownService.takeDown(name, properties.hidesName(name));
            if (result.deleted() + result.cleared() == 0) {
                // 로그에는 회사 이름을 남기지 않는다. 순번은 내림 목록, 이름 가림 목록을 이은 순서다.
                log.warn("내린 공고 0건. 이미 처리한 회사일 수 있음. 처음이면 회사 이름 표기를 확인하세요. 순번={}", i + 1);
            } else {
                log.info("회사 요청 내림 처리 deleted={} cleared={}", result.deleted(), result.cleared());
            }
        }
    }
}
