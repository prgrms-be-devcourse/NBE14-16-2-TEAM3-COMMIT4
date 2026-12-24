package com.back.domain.posting.crawl;

import com.back.domain.posting.entity.CompanyNames;
import java.util.List;
import java.util.Map;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * 공고 수집 설정 (app.crawl).
 *
 * @param runOnce 서버를 켤 때 한 번 돌릴 수집기 이름 또는 all
 * @param contact 상대 사이트에 밝히는 연락처. 비어 있으면 수집하지 않는다
 * @param collectors 수집기 이름별 설정. 적지 않은 수집기는 꺼져 있다
 * @param blockedCompanies 내려 달라고 한 회사 이름
 * @param nameHiddenCompanies 이름까지 지워 달라고 한 회사 이름
 */
@ConfigurationProperties("app.crawl")
public record CrawlProperties(
        @DefaultValue("") String runOnce,
        @DefaultValue("") String contact,
        @DefaultValue Map<String, Collector> collectors,
        @DefaultValue List<String> blockedCompanies,
        @DefaultValue List<String> nameHiddenCompanies) {

    public record Collector(@DefaultValue("false") boolean enabled) {}

    public boolean isEnabled(String key) {
        Collector collector = collectors.get(key);
        return collector != null && collector.enabled();
    }

    /** 내려 달라고 한 회사인지. 이 회사의 공고는 다시 모으지 않는다. */
    public boolean isBlocked(String companyName) {
        return contains(blockedCompanies, companyName) || hidesName(companyName);
    }

    public boolean hidesName(String companyName) {
        return contains(nameHiddenCompanies, companyName);
    }

    private static boolean contains(List<String> names, String companyName) {
        return names.stream().anyMatch(name -> CompanyNames.same(name, companyName));
    }
}
