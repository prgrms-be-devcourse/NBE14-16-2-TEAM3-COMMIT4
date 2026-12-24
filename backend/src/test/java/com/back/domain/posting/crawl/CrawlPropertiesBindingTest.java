package com.back.domain.posting.crawl;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.boot.env.YamlPropertySourceLoader;
import org.springframework.core.env.MapPropertySource;
import org.springframework.core.env.StandardEnvironment;
import org.springframework.core.io.ClassPathResource;

class CrawlPropertiesBindingTest {

    private CrawlProperties bind(Map<String, Object> variables) throws IOException {
        StandardEnvironment environment = new StandardEnvironment();
        environment.getPropertySources().addFirst(new MapPropertySource("variables", variables));
        new YamlPropertySourceLoader()
                .load("application", new ClassPathResource("application.yml"))
                .forEach(environment.getPropertySources()::addLast);
        return Binder.get(environment).bind("app.crawl", CrawlProperties.class).get();
    }

    @Test
    @DisplayName("내릴 회사 이름은 환경 변수에서 쉼표로 나눠 읽는다")
    void companiesFromEnvironment() throws IOException {
        CrawlProperties properties = bind(Map.of(
                "CRAWL_BLOCKED_COMPANIES", "지어낸상사,꾸민물산",
                "CRAWL_NAME_HIDDEN_COMPANIES", "가짜상회"));

        assertThat(properties.blockedCompanies()).containsExactly("지어낸상사", "꾸민물산");
        assertThat(properties.nameHiddenCompanies()).containsExactly("가짜상회");
    }

    @Test
    @DisplayName("환경 변수가 비어 있으면 목록도 비어 있다")
    void emptyByDefault() throws IOException {
        CrawlProperties properties = bind(Map.of("CRAWL_BLOCKED_COMPANIES", "", "CRAWL_NAME_HIDDEN_COMPANIES", ""));

        assertThat(properties.blockedCompanies()).isEmpty();
        assertThat(properties.nameHiddenCompanies()).isEmpty();
    }
}
