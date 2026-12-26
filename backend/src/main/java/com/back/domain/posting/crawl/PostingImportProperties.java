package com.back.domain.posting.crawl;

import java.util.List;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * 공고 가져오기 설정 (app.posting-import).
 *
 * @param dailyLimit 한 사람이 하루에 새로 가져올 수 있는 공고 수
 * @param blockedHosts 약관이 금지했거나 읽지 않기로 정한 곳. 적은 이름과 그 하위 주소를 읽지 않는다
 */
@ConfigurationProperties("app.posting-import")
public record PostingImportProperties(
        @DefaultValue("30") int dailyLimit, @DefaultValue List<String> blockedHosts) {}
