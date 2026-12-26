package com.back.domain.posting.crawl;

import java.util.List;
import java.util.Locale;
import org.springframework.stereotype.Component;

/**
 * 가져오기에서 오너가 정하는 두 가지. 바뀌면 여기만 고친다.
 *
 * <ul>
 *   <li>무엇을 채용 공고로 볼지: 채용 공고 정보(JSON-LD JobPosting)가 있거나, 제목이 있고 본문에 공고 낱말이 2개 이상 있다.
 *   <li>약관이 자동 읽기를 금지한 곳: 설정(app.posting-import.blocked-hosts)에 적은 호스트와 그 하위 주소는 읽지 않는다.
 * </ul>
 */
@Component
public class ImportPolicy {

    /** 본문에서 찾는 공고 낱말. 빈칸과 대소문자는 가리지 않는다. 소문자, 빈칸 없이 적는다. */
    private static final List<String> POSTING_WORDS =
            List.of("주요업무", "담당업무", "자격요건", "지원자격", "우대", "responsibilities", "requirements", "qualifications");

    /** 서로 다른 낱말이 이만큼 있어야 공고다. */
    private static final int REQUIRED_WORDS = 2;

    private final PostingImportProperties properties;

    public ImportPolicy(PostingImportProperties properties) {
        this.properties = properties;
    }

    /** 이 호스트를 읽어도 되는지. */
    public boolean allowsHost(String host) {
        // "example.com." 처럼 끝에 점을 붙인 것도 같은 곳이다.
        String name = host.toLowerCase(Locale.ROOT).replaceFirst("\\.$", "");
        return properties.blockedHosts().stream()
                .noneMatch(blocked -> name.equals(blocked) || name.endsWith("." + blocked));
    }

    /** 제목이 있는 페이지를 채용 공고로 볼지. */
    public boolean isJobPosting(PageContent content) {
        if (content.structured()) {
            return true;
        }
        if (content.description() == null) {
            return false;
        }
        String text = content.description().replaceAll("(?U)\\s", "").toLowerCase(Locale.ROOT);
        return POSTING_WORDS.stream().filter(text::contains).count() >= REQUIRED_WORDS;
    }
}
