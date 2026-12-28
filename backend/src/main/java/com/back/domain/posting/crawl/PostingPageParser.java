package com.back.domain.posting.crawl;

import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.Optional;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import org.jsoup.Jsoup;
import org.jsoup.nodes.Document;
import org.jsoup.nodes.Element;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** 페이지에서 회사, 제목, 마감일, 본문을 뽑는다. AI 를 쓰지 않는다. */
final class PostingPageParser {

    private static final int MAX_COMPANY = 100;
    private static final int MAX_TITLE = 200;
    private static final int MAX_DESCRIPTION = 20_000;
    private static final JsonMapper JSON = JsonMapper.builder().build();

    private PostingPageParser() {}

    static PageContent parse(Document document) {
        JsonNode posting = jsonLd(document).orElse(null);
        String title = null;
        String company = null;
        LocalDate deadline = null;
        String description = null;
        if (posting != null) {
            title = text(posting.path("title"));
            JsonNode organization = posting.path("hiringOrganization");
            company = text(organization.isObject() ? organization.path("name") : organization);
            deadline = date(text(posting.path("validThrough")));
            JsonNode body = posting.path("description");
            String html = body.isString() ? body.stringValue() : null;
            description = html == null ? null : lines(html);
        }
        if (title == null) {
            title = Stream.of(meta(document, "og:title"), clean(document.title()), first(document, "h1"))
                    .filter(value -> value != null)
                    .findFirst()
                    .orElse(null);
        }
        if (company == null) {
            company = meta(document, "og:site_name");
        }
        if (description == null) {
            description = mainText(document);
        }
        return new PageContent(
                cut(company, MAX_COMPANY),
                cut(title, MAX_TITLE),
                deadline,
                cut(description, MAX_DESCRIPTION),
                posting != null);
    }

    private static Optional<JsonNode> jsonLd(Document document) {
        return document.select("script[type=application/ld+json]").stream()
                .map(script -> {
                    try {
                        return find(JSON.readTree(script.data()), 0);
                    } catch (JacksonException e) {
                        return null;
                    }
                })
                .filter(node -> node != null)
                .findFirst();
    }

    // 배열과 @graph 안까지 본다. 남이 만든 JSON 이라 깊이를 제한한다.
    private static JsonNode find(JsonNode node, int depth) {
        if (node == null || depth > 5) {
            return null;
        }
        if (node.isObject()) {
            JsonNode type = node.path("@type");
            boolean posting = type.isArray()
                    ? type.valueStream().anyMatch(item -> "JobPosting".equals(text(item)))
                    : "JobPosting".equals(text(type));
            return posting ? node : find(node.get("@graph"), depth + 1);
        }
        if (node.isArray()) {
            return node.valueStream()
                    .map(item -> find(item, depth + 1))
                    .filter(found -> found != null)
                    .findFirst()
                    .orElse(null);
        }
        return null;
    }

    private static String text(JsonNode node) {
        return node.isString() ? clean(node.stringValue()) : null;
    }

    private static LocalDate date(String value) {
        if (value == null || value.length() < 10) {
            return null;
        }
        try {
            return LocalDate.parse(value.substring(0, 10));
        } catch (DateTimeParseException e) {
            return null;
        }
    }

    private static String meta(Document document, String property) {
        Element element = document.selectFirst("meta[property=" + property + "]");
        return element == null ? null : clean(element.attr("content"));
    }

    private static String first(Document document, String query) {
        Element element = document.selectFirst(query);
        return element == null ? null : clean(element.text());
    }

    private static String mainText(Document document) {
        Document copy = document.clone();
        copy.select("nav, header, footer, script, style, noscript").remove();
        Element main = copy.selectFirst("main, article");
        return cleanLines(AtsCollector.plain(main == null ? copy.body() : main));
    }

    // 태그 없는 글은 적힌 줄바꿈이 경계다.
    private static String lines(String html) {
        return cleanLines(
                AtsCollector.plain(Jsoup.parseBodyFragment(html.contains("<") ? html : html.replace("\n", "<br>"))
                        .body()));
    }

    /** 줄마다 {@link #clean} 한다. 한 줄로 합치면 "Recruiter:" 처럼 줄 끝까지 지우는 규칙이 뒤의 요건까지 지운다. */
    private static String cleanLines(String value) {
        String joined = value.lines()
                .map(PostingPageParser::clean)
                .filter(line -> line != null)
                .collect(Collectors.joining("\n"));
        return joined.isEmpty() ? null : joined;
    }

    /** 빈칸을 하나로 모은다. 보이는 글자가 남지 않으면 null. */
    private static String clean(String value) {
        String collapsed = value.replaceAll("(?U)\\s+", " ").strip();
        return collapsed.matches(VisibleText.PATTERN) ? collapsed : null;
    }

    private static String cut(String value, int max) {
        if (value == null || value.length() <= max) {
            return value;
        }
        int end = Character.isHighSurrogate(value.charAt(max - 1)) ? max - 1 : max;
        return value.substring(0, end);
    }
}
