package com.back.domain.posting.crawl;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.boot.env.YamlPropertySourceLoader;
import org.springframework.core.env.EnumerablePropertySource;
import org.springframework.core.io.ClassPathResource;

/** 회사 목록 파일(crawl-companies.yml)의 칸을 본다. 회사를 더해도 이 테스트는 고치지 않는다. */
class CrawlCompaniesFileTest {

    private static final Pattern NAME =
            Pattern.compile("app\\.crawl\\.((?:greenhouse|lever|midas|workday|html)\\.[^.]+)\\.([^.]+)");
    private static final Set<String> FIELDS =
            Set.of("company", "link-prefix", "checked", "terms", "terms-url", "robots");
    // 자체 채용 화면(html)은 주소 앞부분 대신 화면을 읽는 칸을 적는다
    private static final Set<String> SCREEN_REQUIRED =
            Set.of("list-url", "row", "title", "link-pattern", "link-template");
    private static final Set<String> SCREEN_OPTIONAL =
            Set.of("experience", "date", "place", "korean-places", "total", "body");
    private static final Set<String> TERMS = Set.of("금지 없음", "못 찾음", "적용 범위 밖");
    private static final Set<String> ROBOTS = Set.of("허용", "파일 없음");

    @Test
    @DisplayName("목록 파일의 모든 회사는 꼭 적을 칸이 있고 정해진 값이다")
    void listFileHasNoProblems() throws IOException {
        Map<String, Object> entries = new LinkedHashMap<>();
        for (var source :
                new YamlPropertySourceLoader().load("companies", new ClassPathResource("crawl-companies.yml"))) {
            var enumerable = (EnumerablePropertySource<?>) source;
            for (String name : enumerable.getPropertyNames()) {
                entries.put(name, enumerable.getProperty(name));
            }
        }

        assertThat(entries).isNotEmpty();
        assertThat(problems(entries)).isEmpty();
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', textBlock = """
                    company     |            | company
                    checked     |            | checked
                    checked     | 12월 24일   | checked
                    terms       |            | terms
                    terms       | 모름        | terms
                    terms-url   |            | terms-url
                    terms-url   | 약관 화면    | terms-url
                    terms       | 못 찾음      | terms-url
                    robots      |            | robots
                    robots      | 막음        | robots
                    link-prefix | ''         | link-prefix
                    link_prefix | https://example.com/ | link_prefix
                    """)
    @DisplayName("칸이 비었거나 정해진 값이 아니거나 모르는 칸이면 문제로 잡는다")
    void findsBadField(String field, String value, String reported) {
        Map<String, Object> entries = good();
        String name = "app.crawl.greenhouse.example." + field;
        if (value == null) {
            entries.remove(name);
        } else {
            entries.put(name, value);
        }

        assertThat(problems(entries)).containsExactly("greenhouse.example." + reported);
    }

    @Test
    @DisplayName("약관을 못 찾았으면 약관 주소를 비운다")
    void acceptsNoTermsUrlWhenTermsNotFound() {
        Map<String, Object> entries = good();
        entries.put("app.crawl.greenhouse.example.terms", "못 찾음");
        entries.put("app.crawl.greenhouse.example.terms-url", "");

        assertThat(problems(entries)).isEmpty();
    }

    @Test
    @DisplayName("약관을 못 찾았어도 약관 주소 칸이 없으면 문제로 잡는다")
    void findsMissingTermsUrlWhenTermsNotFound() {
        Map<String, Object> entries = good();
        entries.put("app.crawl.greenhouse.example.terms", "못 찾음");
        entries.remove("app.crawl.greenhouse.example.terms-url");

        assertThat(problems(entries)).containsExactly("greenhouse.example.terms-url");
    }

    @Test
    @DisplayName("greenhouse, lever, midas, workday 아래 회사가 아닌 설정은 문제로 잡는다")
    void findsUnknownSystem() {
        assertThat(problems(Map.of("app.crawl.grenhouse.example.company", "예시회사")))
                .containsExactly("app.crawl.grenhouse.example.company");
    }

    @Test
    @DisplayName("다른 채용 시스템에 같은 이름표가 있어도 칸을 따로 본다")
    void checksSameLabelOfEachSystemSeparately() {
        Map<String, Object> entries = good();
        entries.put("app.crawl.lever.example.company", "예시회사");

        assertThat(problems(entries))
                .containsExactly(
                        "lever.example.checked",
                        "lever.example.terms",
                        "lever.example.terms-url",
                        "lever.example.robots");
    }

    @Test
    @DisplayName("저장되는 원문 링크는 https 라서 http 로 적은 앞부분은 문제로 잡는다")
    void findsHttpLinkPrefix() {
        Map<String, Object> entries = good();
        entries.put("app.crawl.greenhouse.example.link-prefix", "http://example.com/");

        assertThat(problems(entries)).containsExactly("greenhouse.example.link-prefix");
    }

    @ParameterizedTest
    @CsvSource(
            value = {"NONE", "https://example.wd3.myworkdayjobs.com/Careers/", "https://example.com/Careers/job/"},
            nullValues = "NONE")
    @DisplayName("워크데이는 link-prefix 를 꼭 사이트의 공고 주소 앞부분으로 적는다")
    void findsBadWorkdayLinkPrefix(String prefix) {
        Map<String, Object> entries = new LinkedHashMap<>();
        good().forEach((name, value) -> entries.put(name.replace(".greenhouse.", ".workday."), value));
        if (prefix != null) {
            entries.put("app.crawl.workday.example.link-prefix", prefix);
        }

        assertThat(problems(entries)).containsExactly("workday.example.link-prefix");
    }

    @Test
    @DisplayName("자체 화면은 화면 칸이 빠지거나 https 가 아니거나 모르는 칸이면 문제로 잡는다")
    void checksHtmlSite() {
        Map<String, Object> entries = new LinkedHashMap<>();
        good().forEach((name, value) -> entries.put(name.replace("greenhouse", "html"), value));
        entries.put("app.crawl.html.example.list-url", "http://example.com/jobs");
        entries.put("app.crawl.html.example.row", "a.row");
        entries.put("app.crawl.html.example.link-pattern", "no=([0-9]+)");
        entries.put("app.crawl.html.example.link-template", "https://example.com/view?no={1}");
        entries.put("app.crawl.html.example.link-prefix", "https://example.com/");

        assertThat(problems(entries))
                .containsExactlyInAnyOrder("html.example.list-url", "html.example.title", "html.example.link-prefix");
    }

    private static Map<String, Object> good() {
        Map<String, Object> entries = new LinkedHashMap<>();
        entries.put("app.crawl.greenhouse.example.company", "예시회사");
        entries.put("app.crawl.greenhouse.example.checked", "2026-12-28");
        entries.put("app.crawl.greenhouse.example.terms", "금지 없음");
        entries.put("app.crawl.greenhouse.example.terms-url", "https://example.com/terms");
        entries.put("app.crawl.greenhouse.example.robots", "허용");
        return entries;
    }

    /** 문제가 있는 곳을 "시스템.이름표.칸"(회사 설정이 아니면 설정 이름)으로 돌려준다. */
    private static List<String> problems(Map<String, Object> entries) {
        List<String> problems = new ArrayList<>();
        Map<String, Map<String, String>> boards = new LinkedHashMap<>();
        entries.forEach((name, value) -> {
            Matcher matcher = NAME.matcher(name);
            if (!matcher.matches()) {
                problems.add(name);
                return;
            }
            boards.computeIfAbsent(matcher.group(1), board -> new LinkedHashMap<>())
                    .put(matcher.group(2), value == null ? "" : value.toString());
        });
        boards.forEach((board, fields) -> {
            boolean screen = board.startsWith("html.");
            fields.keySet().stream()
                    .filter(field -> screen
                            ? field.equals("link-prefix")
                                    || !(FIELDS.contains(field)
                                            || SCREEN_REQUIRED.contains(field)
                                            || SCREEN_OPTIONAL.contains(field))
                            : !FIELDS.contains(field))
                    .forEach(field -> problems.add(board + "." + field));
            if (screen) {
                SCREEN_REQUIRED.stream()
                        .filter(field -> fields.getOrDefault(field, "").isBlank())
                        .forEach(field -> problems.add(board + "." + field));
                for (String address : List.of("list-url", "link-template")) {
                    String value = fields.getOrDefault(address, "");
                    if (!value.isBlank() && !value.startsWith("https://")) {
                        problems.add(board + "." + address);
                    }
                }
            }
            if (fields.getOrDefault("company", "").isBlank()) {
                problems.add(board + ".company");
            }
            if (!isDate(fields.getOrDefault("checked", ""))) {
                problems.add(board + ".checked");
            }
            String terms = fields.getOrDefault("terms", "");
            if (!TERMS.contains(terms)) {
                problems.add(board + ".terms");
            }
            String termsUrl = fields.getOrDefault("terms-url", "");
            if (!fields.containsKey("terms-url")
                    || (terms.equals("못 찾음") ? !termsUrl.isEmpty() : TERMS.contains(terms) && !isAddress(termsUrl))) {
                problems.add(board + ".terms-url");
            }
            if (!ROBOTS.contains(fields.getOrDefault("robots", ""))) {
                problems.add(board + ".robots");
            }
            if (!screen
                    && (board.startsWith("workday.")
                            ? !WorkdayCollector.LINK_PREFIX
                                    .matcher(fields.getOrDefault("link-prefix", ""))
                                    .matches()
                            : fields.containsKey("link-prefix")
                                    && !fields.get("link-prefix").startsWith("https://"))) {
                problems.add(board + ".link-prefix");
            }
        });
        return problems;
    }

    private static boolean isDate(String value) {
        try {
            LocalDate.parse(value);
            return true;
        } catch (DateTimeParseException exception) {
            return false;
        }
    }

    private static boolean isAddress(String value) {
        return value.startsWith("https://") || value.startsWith("http://");
    }
}
