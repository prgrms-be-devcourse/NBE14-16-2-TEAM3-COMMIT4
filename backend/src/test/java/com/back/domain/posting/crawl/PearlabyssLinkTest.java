package com.back.domain.posting.crawl;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.IOException;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.boot.context.properties.source.MapConfigurationPropertySource;
import org.springframework.boot.env.YamlPropertySourceLoader;
import org.springframework.core.env.EnumerablePropertySource;
import org.springframework.core.io.ClassPathResource;

/** 목록 파일에 적은 펄어비스 설정이 공고 번호를 어디까지 받는지 지어낸 링크로 본다. */
class PearlabyssLinkTest {

    private static final String LIST = "https://www.pearlabyss.com/ko-KR/Company/Careers/List";
    private static final String LINK = "https://www.pearlabyss.com/ko-KR/Company/Careers/detail?_jobOpeningNo=";

    @ParameterizedTest
    @CsvSource({
        "?_jobOpeningNo=123, true",
        "?_jobOpeningNo=123&_page=1, true",
        "?_page=1&_jobOpeningNo=123, true",
        "?_jobOpeningNo=123#top, true",
        "?_jobOpeningNo=123.4, false",
        "?_jobOpeningNo=123%41, false",
        "?_jobOpeningNo=123A, false",
        "?_jobOpeningNo=123/4, false",
        "?x_jobOpeningNo=123, false",
        "?q=._jobOpeningNo=123, false"
    })
    @DisplayName("번호 뒤는 &, #, 끝만 받는다")
    void readsOnlyWholeNumber(String query, boolean accepted) throws IOException {
        FakeSite site = new FakeSite();
        site.html(
                LIST,
                "<button data-jobgroupcode=\"0\"><span class=\"count\">1</span></button>"
                        + "<a class=\"career_list_item\" href=\"/Company/Careers/detail" + query + "\">"
                        + "<div class=\"cell_title\"><p class=\"title\">지어낸 직무</p>"
                        + "<span class=\"full_day\">상시채용</span></div>"
                        + "<div class=\"cell_office\">홈 원</div></a>");
        HtmlCollector collector = new HtmlCollector("pearlabyss", pearlabyss(), null);
        CrawlSession session =
                new CrawlSession(site, new RequestThrottle(() -> 0L, duration -> {}), collector.hosts(), "team");

        List<PostingCollector.PostingTask> tasks = collector.list(session);

        if (accepted) {
            assertThat(tasks).hasSize(1);
            assertThat(tasks.getFirst().read().sourceUrl()).isEqualTo(LINK + "123");
        } else {
            // 링크를 못 뽑으면 공고는 담지 않고, 회차를 실패시켜 마감을 막는 작업만 남는다
            assertThat(tasks).hasSize(1);
            assertThatThrownBy(() -> tasks.getFirst().read()).isInstanceOf(IllegalStateException.class);
        }
    }

    private static HtmlCollector.Site pearlabyss() throws IOException {
        Map<String, Object> entries = new LinkedHashMap<>();
        for (var source :
                new YamlPropertySourceLoader().load("companies", new ClassPathResource("crawl-companies.yml"))) {
            var enumerable = (EnumerablePropertySource<?>) source;
            for (String name : enumerable.getPropertyNames()) {
                entries.put(name, String.valueOf(enumerable.getProperty(name)));
            }
        }
        return new Binder(new MapConfigurationPropertySource(entries))
                .bind("app.crawl.html.pearlabyss", HtmlCollector.Site.class)
                .get();
    }
}
