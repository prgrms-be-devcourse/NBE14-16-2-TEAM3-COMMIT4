package com.back.domain.posting.requirement;

import java.net.URI;
import java.util.Locale;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * 공고 요건 정리 설정.
 *
 * @param realPostingsEnabled 수집한 공고(공공기관, 회사)와 가져온 공고 가운데 실제 공고도 AI 에 보낼지. 시험용 주소(example.com, .example, .test)의
 *     공고는 늘 정리한다
 * @param collectedDailyCap 수집 공고 요건 정리의 서버 전체 하루 상한. 실패한 호출도 센다. 넘친 공고는 다음 날 정리한다
 */
@ConfigurationProperties("app.ai")
public record RequirementProperties(
        @DefaultValue("false") boolean realPostingsEnabled,
        @DefaultValue("300") int collectedDailyCap) {

    public boolean allows(String sourceUrl) {
        if (realPostingsEnabled) {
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
