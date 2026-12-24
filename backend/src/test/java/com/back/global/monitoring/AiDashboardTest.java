package com.back.global.monitoring;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.back.domain.ai.client.AiCallException;
import com.back.domain.ai.client.AiClient;
import com.back.domain.ai.client.AiFailure;
import com.back.domain.ai.client.AiReply;
import com.back.domain.ai.entity.AiCallType;
import com.back.domain.ai.service.AiCallRequest;
import com.back.domain.ai.service.AiCallService;
import com.back.domain.ai.service.AiSaved;
import com.back.support.ScriptedAiClient;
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
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalManagementPort;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/** AI 를 가짜로 부른 뒤 관리용 포트의 숫자와 AI 상황판 파일이 서로 맞는지 본다. */
@SpringBootTest(
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        useMainMethod = SpringBootTest.UseMainMethod.ALWAYS,
        properties = {
            "management.server.port=0",
            "spring.test.metrics.export=true",
            "app.ai.gemini.model=" + ScriptedAiClient.MODEL
        })
@ActiveProfiles("test")
@Import(TestcontainersConfiguration.class)
class AiDashboardTest {

    private static final Path DASHBOARD = Path.of("../monitoring/grafana/dashboards/ai-status.json");

    /** 분석 요청(CM4-78)이 남길 숫자. 아직 없어서 비어 있어야 한다. */
    private static final Set<String> NOT_YET =
            Set.of("ai_analysis_reused_total", "ai_analysis_unavailable_total", "ai_analysis_blocked_total");

    private static final Set<String> LABELS = Set.of("job", "type", "result", "reason", "model");

    @Autowired
    private AiCallService aiCallService;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private ObjectMapper objectMapper;

    @MockitoBean
    private AiClient aiClient;

    @LocalManagementPort
    private int managementPort;

    private long lastLogId;

    record Answer(String summary) {}

    @BeforeEach
    void setUp() {
        lastLogId = jdbcTemplate.queryForObject("select coalesce(max(id), 0) from ai_call_logs", Long.class);
    }

    @AfterEach
    void cleanUp() {
        jdbcTemplate.update("delete from ai_call_logs where id > ?", lastLogId);
    }

    @Test
    @DisplayName("가짜 AI 를 부르면 호출 수가 오르고, 실패는 이유별로 보이며, 사용자를 알아볼 이름표가 없다")
    void callsChangeNumbers() throws Exception {
        ScriptedAiClient scripted = new ScriptedAiClient()
                .reply("{\"summary\": \"x\"}")
                .fail(AiFailure.TIMEOUT)
                .then(prompt -> new AiReply("{\"summary\": \"x\"}", "unseen-model", 1, 1));
        org.mockito.Mockito.when(aiClient.ask(org.mockito.ArgumentMatchers.any()))
                .thenAnswer(call -> scripted.ask(call.getArgument(0)));
        double successBefore = calls("success", "none", ScriptedAiClient.MODEL);
        double timeoutBefore = calls("failure", "TIMEOUT", "none");

        // 주인 없는 요건 정리 호출은 동의와 사용자 상한을 보지 않는다.
        aiCallService.call(request(), answer -> AiSaved.notCounted(1));
        assertThatThrownBy(() -> aiCallService.call(request(), answer -> AiSaved.notCounted(1)))
                .isInstanceOf(AiCallException.class);

        // 응답에 처음 보는 모델 이름이 와도 그 이름은 숫자에 남지 않는다.
        double otherBefore = calls("success", "none", "other");
        aiCallService.call(request(), answer -> AiSaved.notCounted(1));

        assertThat(calls("success", "none", "other")).isEqualTo(otherBefore + 1);
        assertThat(scrape()).doesNotContain("unseen-model");
        assertThat(calls("success", "none", ScriptedAiClient.MODEL)).isEqualTo(successBefore + 1);
        assertThat(calls("failure", "TIMEOUT", "none")).isEqualTo(timeoutBefore + 1);
        assertThat(scrape().lines().filter(line -> line.startsWith("ai_call_")))
                .allSatisfy(line -> assertThat(labels(line)).isSubsetOf(LABELS));
    }

    @Test
    @DisplayName("상황판은 실제로 나오는 숫자와 CM4-78 의 3가지만 그리고, 정해진 이름표만 쓴다")
    void dashboardUsesExistingNumbers() throws Exception {
        List<String> expressions = new ArrayList<>();
        JsonNode dashboard = objectMapper.readTree(Files.readString(DASHBOARD));
        for (JsonNode panel : dashboard.path("panels")) {
            for (JsonNode target : panel.path("targets")) {
                expressions.add(target.path("expr").asString());
            }
        }
        String scrape = scrape();

        Set<String> used = new java.util.TreeSet<>();
        Pattern metric = Pattern.compile("\\bai_[a-z_]+");
        for (String expression : expressions) {
            Matcher matcher = metric.matcher(expression);
            while (matcher.find()) {
                used.add(matcher.group());
            }
            Matcher by = Pattern.compile("by \\(([^)]*)\\)").matcher(expression);
            while (by.find()) {
                assertThat(by.group(1).split(",\\s*")).isSubsetOf(LABELS);
            }
        }

        assertThat(used).containsAll(NOT_YET).contains("ai_call_duration_seconds_count");
        assertThat(used)
                .filteredOn(name -> !NOT_YET.contains(name))
                .allSatisfy(name -> assertThat(scrape).contains("\n" + name + "{"));
    }

    @Test
    @DisplayName("실패 칸은 실패만 세고, 기간 칸은 누적값이 아니라 늘어난 수를 센다")
    void panelsCountFailuresAndIncreases() throws Exception {
        JsonNode dashboard = objectMapper.readTree(Files.readString(DASHBOARD));
        int failurePanels = 0;
        int countingExpressions = 0;
        for (JsonNode panel : dashboard.path("panels")) {
            boolean failure = panel.path("title").asString().contains("실패");
            failurePanels += failure ? 1 : 0;
            // 추이 칸은 점 사이에 빈틈이 없게 조회 간격을 따라 넓어지는 구간을, 총수 칸은 고른 기간을 본다.
            String window = panel.path("title").asString().contains("추이") ? "$__rate_interval" : "$__range";
            for (JsonNode target : panel.path("targets")) {
                String expression = target.path("expr").asString();
                if (failure) {
                    assertThat(expression).contains("result=\"failure\"");
                }
                Matcher counted = Pattern.compile("ai_call_(duration_seconds_(count|sum)|tokens_\\w+_total)")
                        .matcher(expression);
                while (counted.find()) {
                    countingExpressions++;
                    assertThat(expression.substring(0, counted.start())).endsWith("increase(");
                    assertThat(expression.substring(counted.end()))
                            .matches("(?s)\\{[^}]*}\\[" + Pattern.quote(window) + "].*");
                }
            }
        }
        // 칸이 사라지거나 이름이 바뀌어 아무것도 확인하지 않는 일을 막는다.
        assertThat(failurePanels).isEqualTo(3);
        assertThat(countingExpressions).isGreaterThanOrEqualTo(10);
    }

    private AiCallRequest<Answer> request() {
        return new AiCallRequest<>(AiCallType.REQUIREMENT, null, null, null, "요약해 주세요", "글", Answer.class);
    }

    private double calls(String result, String reason, String model) throws Exception {
        return scrape().lines()
                .filter(line -> line.startsWith("ai_call_duration_seconds_count{")
                        && line.contains("type=\"REQUIREMENT\"")
                        && line.contains("result=\"" + result + "\"")
                        && line.contains("reason=\"" + reason + "\"")
                        && line.contains("model=\"" + model + "\""))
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
