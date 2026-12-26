package com.back.domain.posting.requirement;

import com.back.domain.posting.crawl.PostingCollector;
import java.net.URI;
import java.util.Locale;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * 공고 요건 정리 설정.
 *
 * @param realPostingsEnabled 공공기관에서 수집한 실제 공고도 AI 에 보낼지. 참이어도 다른 실제 공고는 보내지 않는다. 시험용 주소(example.com,
 *     .example, .test)의 공고는 늘 정리한다
 * @param collectedDailyCap 수집 공고 요건 정리의 서버 전체 하루 상한. 실패한 호출도 센다. 넘친 공고는 다음 날 정리한다
 */
@ConfigurationProperties("app.ai")
public record RequirementProperties(
        @DefaultValue("false") boolean realPostingsEnabled,
        @DefaultValue("300") int collectedDailyCap) {

    public boolean allows(String sourceUrl, Long ownerUserId) {
        // 가져온 공고의 본문은 사용자가 준 글이라 주소가 공공기관이어도 보내지 않는다.
        if (realPostingsEnabled && ownerUserId == null && sourceUrl.startsWith(PostingCollector.PUBLIC_JOBS_PREFIX)) {
            return true;
        }
        try {
            String host = URI.create(sourceUrl).getHost();
            if (host == null) {
                return false;
            }
            String name = host.toLowerCase(Locale.ROOT);
            return name.equals("example.com")
                    || name.endsWith(".example.com")
                    || name.endsWith(".example")
                    || name.endsWith(".test");
        } catch (IllegalArgumentException e) {
            return false;
        }
    }
}
