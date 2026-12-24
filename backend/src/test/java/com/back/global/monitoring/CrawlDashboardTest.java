package com.back.global.monitoring;

import static org.assertj.core.api.Assertions.assertThat;

import com.back.domain.posting.crawl.CollectedPosting;
import com.back.domain.posting.crawl.CrawlRunner;
import com.back.domain.posting.crawl.CrawlSession;
import com.back.domain.posting.crawl.PostingCollector;
import com.back.support.TestcontainersConfiguration;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.web.server.LocalManagementPort;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/** 가짜 수집기를 돌린 뒤 관리용 포트의 숫자와 크롤링 상황판 파일이 서로 맞는지 본다. 실제 사이트는 부르지 않는다. */
@SpringBootTest(
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        useMainMethod = SpringBootTest.UseMainMethod.ALWAYS,
        properties = {
            "management.server.port=0",
            "spring.test.metrics.export=true",
            "app.crawl.run-once=",
            "app.crawl.contact=team@dash.example",
            "app.crawl.collectors.dash-idle.enabled=true",
            "app.crawl.collectors.dash-ok.enabled=true",
            "app.crawl.collectors.dash-failed.enabled=true",
            "app.crawl.collectors.dash-empty.enabled=true"
        })
@ActiveProfiles("test")
@Import({TestcontainersConfiguration.class, CrawlDashboardTest.FakeCollectors.class})
class CrawlDashboardTest {

    private static final Path DASHBOARD = Path.of("../monitoring/grafana/dashboards/crawl-status.json");

    private static final Set<String> LABELS = Set.of("job", "collector", "result", "outcome", "reason");

    @Autowired
    private CrawlRunner runner;

    @Autowired
    private ObjectMapper objectMapper;

    @LocalManagementPort
    private int managementPort;

    @TestConfiguration(proxyBeanMethods = false)
    static class FakeCollectors {

        @Bean
        PostingCollector dashIdle() {
            return fake("dash-idle", List.of());
        }

        @Bean
        PostingCollector dashOk() {
            return fake("dash-ok", List.of(() -> posting("dash-ok", 1), () -> posting("dash-ok", 2)));
        }

        @Bean
        PostingCollector dashFailed() {
            return fake("dash-failed", List.of(() -> {
                throw new IllegalStateException("읽지 못함");
            }));
        }

        @Bean
        PostingCollector dashEmpty() {
            return fake("dash-empty", List.of());
        }

        @Bean
        PostingCollector dashOff() {
            return fake("dash-off", List.of());
        }
    }

    @Test
    @DisplayName("아직 돌지 않은 켜진 수집기는 0 으로 보이고 마지막 성공이 없다. 꺼진 수집기는 없다")
    void idleCollectorStartsAtZero() throws Exception {
        for (String result :
                List.of("fetched", "created", "updated", "duplicate", "skipped", "failed", "removed", "reopened")) {
            assertThat(value("crawl_postings_total", "dash-idle", "result=\"" + result + "\""))
                    .isZero();
        }
        for (String outcome : List.of("success", "failed", "blocked")) {
            assertThat(value("crawl_runs_total", "dash-idle", "outcome=\"" + outcome + "\""))
                    .isZero();
        }
        assertThat(value("crawl_removal_skipped_total", "dash-idle", "reason=\"empty_list\""))
                .isZero();
        assertThat(value("crawl_run_duration_seconds_count", "dash-idle", "")).isZero();
        assertThat(scrape().lines().filter(line -> line.contains("collector=\"dash-idle\"")))
                .noneMatch(line -> line.startsWith("crawl_last_success_timestamp"));
        assertThat(scrape()).doesNotContain("collector=\"dash-off\"");
    }

    @Test
    @Transactional
    @DisplayName("돌리면 숫자가 바뀐다. 실패만 한 수집기는 마지막 성공이 없고, 목록이 빈 수집기는 따로 센다")
    void runChangesNumbers() throws Exception {
        runner.run("dash-ok");
        runner.run("dash-failed");
        runner.run("dash-empty");

        assertThat(value("crawl_postings_total", "dash-ok", "result=\"fetched\""))
                .isEqualTo(2);
        assertThat(value("crawl_postings_total", "dash-ok", "result=\"created\""))
                .isEqualTo(2);
        assertThat(value("crawl_runs_total", "dash-ok", "outcome=\"success\"")).isEqualTo(1);
        assertThat(value("crawl_last_success_timestamp", "dash-ok", "")).isPositive();
        assertThat(value("crawl_postings_total", "dash-failed", "result=\"failed\""))
                .isEqualTo(1);
        assertThat(value("crawl_runs_total", "dash-failed", "outcome=\"failed\""))
                .isEqualTo(1);
        assertThat(value("crawl_last_success_timestamp", "dash-failed", "")).isEqualTo(-1);
        assertThat(value("crawl_removal_skipped_total", "dash-empty", "reason=\"empty_list\""))
                .isEqualTo(1);
        // 이름표에 공고 제목, 회사 이름, 주소가 들어가지 않는다.
        assertThat(scrape().lines().filter(line -> line.startsWith("crawl_"))).allSatisfy(line -> {
            assertThat(labels(line)).isSubsetOf(LABELS);
            assertThat(line).doesNotContain("시험 직무", "시험상사", "dash.example");
        });
    }

    @Test
    @DisplayName("상황판은 실제로 나오는 숫자와 정해진 이름표만 쓰고, 수집기 이름을 적어 두지 않는다")
    void dashboardUsesExistingNumbers() throws Exception {
        List<String> expressions = expressions();
        String scrape = scrape();

        Set<String> used = new TreeSet<>();
        Pattern metric = Pattern.compile("\\bcrawl_[a-z_]+");
        for (String expression : expressions) {
            Matcher matcher = metric.matcher(expression);
            while (matcher.find()) {
                used.add(matcher.group());
            }
            Matcher by = Pattern.compile("by \\(([^)]*)\\)").matcher(expression);
            while (by.find()) {
                assertThat(by.group(1).split(",\\s*")).isSubsetOf(LABELS);
            }
            assertThat(expression).contains("job=\"backend\"").doesNotContainPattern("collector\\s*[=!]");
        }

        // 마지막 성공은 성공한 수집기가 있어야 나와서 여기서는 이름만 본다.
        assertThat(used)
                .containsExactlyInAnyOrder(
                        "crawl_last_success_timestamp",
                        "crawl_postings_total",
                        "crawl_removal_skipped_total",
                        "crawl_run_duration_seconds_count",
                        "crawl_run_duration_seconds_sum",
                        "crawl_runs_total");
        assertThat(used)
                .filteredOn(name -> !name.equals("crawl_last_success_timestamp"))
                .allSatisfy(name -> assertThat(scrape).contains("\n" + name + "{"));
        // 고른 기간을 보는 식은 누적값이 아니라 그 기간에 늘어난 수를 센다.
        assertThat(expressions)
                .filteredOn(expression -> expression.contains("[$__range]"))
                .isNotEmpty()
                .allSatisfy(expression -> assertThat(expression).contains("increase("));
        String all = String.join("\n", expressions);
        assertThat(all)
                .contains(
                        "result=\"fetched\"",
                        "result=\"created\"",
                        "result=\"duplicate\"",
                        "result=\"updated\"",
                        "result=\"removed\"",
                        "result=\"failed\"",
                        "reason=\"empty_list\"");
    }

    @Test
    @DisplayName("상태 표는 빈 목록 회차를 누적값 그대로 보여 준다. 늘어난 수는 첫 표본부터 1이면 놓친다")
    void statusTableShowsEmptyListTotal() throws Exception {
        JsonNode dashboard = objectMapper.readTree(Files.readString(DASHBOARD));
        List<String> statusTable = new ArrayList<>();
        for (JsonNode panel : dashboard.path("panels")) {
            if (panel.path("title").asString().equals("수집기별 상태")) {
                for (JsonNode target : panel.path("targets")) {
                    statusTable.add(target.path("expr").asString());
                }
            }
        }

        assertThat(statusTable)
                .contains("sum by (collector) (crawl_removal_skipped_total{job=\"backend\",reason=\"empty_list\"})");
    }

    private List<String> expressions() throws IOException {
        List<String> expressions = new ArrayList<>();
        JsonNode dashboard = objectMapper.readTree(Files.readString(DASHBOARD));
        for (JsonNode panel : dashboard.path("panels")) {
            for (JsonNode target : panel.path("targets")) {
                expressions.add(target.path("expr").asString());
            }
        }
        return expressions;
    }

    private static PostingCollector fake(String key, List<PostingCollector.PostingTask> tasks) {
        return new PostingCollector() {
            @Override
            public String key() {
                return key;
            }

            @Override
            public Set<String> hosts() {
                return Set.of("dash.example");
            }

            @Override
            public String urlPrefix() {
                return "https://dash.example/" + key + "/";
            }

            @Override
            public List<PostingTask> list(CrawlSession session) {
                return tasks;
            }
        };
    }

    private static CollectedPosting posting(String key, int number) {
        return new CollectedPosting(
                "시험상사", "시험 직무 " + number, null, null, null, "https://dash.example/" + key + "/" + number);
    }

    /** 숫자 한 줄의 값. 없으면 -1. */
    private double value(String name, String collector, String label) throws Exception {
        return scrape().lines()
                .filter(line -> line.startsWith(name + "{")
                        && line.contains("collector=\"" + collector + "\"")
                        && line.contains(label))
                .mapToDouble(line -> Double.parseDouble(line.substring(line.lastIndexOf(' ') + 1)))
                .findFirst()
                .orElse(-1);
    }

    private static List<String> labels(String line) {
        Matcher matcher = Pattern.compile("([a-z_]+)=\"").matcher(line);
        List<String> labels = new ArrayList<>();
        while (matcher.find()) {
            labels.add(matcher.group(1));
        }
        return labels;
    }

    private String scrape() throws IOException, InterruptedException {
        HttpRequest request = HttpRequest.newBuilder(
                        URI.create("http://127.0.0.1:" + managementPort + "/actuator/prometheus"))
                .build();
        return HttpClient.newHttpClient()
                .send(request, HttpResponse.BodyHandlers.ofString())
                .body();
    }
}
