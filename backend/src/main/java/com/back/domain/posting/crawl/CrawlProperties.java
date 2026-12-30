package com.back.domain.posting.crawl;

import java.util.Map;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * 공고 수집 설정 (app.crawl).
 *
 * @param runOnce 서버를 켤 때 한 번 돌릴 수집기 이름 또는 all
 * @param contact 상대 사이트에 밝히는 연락처. 비어 있으면 수집하지 않는다
 * @param collectors 수집기 이름별 설정. 적지 않은 수집기는 꺼져 있다
 */
@ConfigurationProperties("app.crawl")
public record CrawlProperties(
        @DefaultValue("") String runOnce,
        @DefaultValue("") String contact,
        @DefaultValue Map<String, Collector> collectors) {

    public record Collector(@DefaultValue("false") boolean enabled) {}

    public boolean isEnabled(String key) {
        Collector collector = collectors.get(key);
        return collector != null && collector.enabled();
    }
}
