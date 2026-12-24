package com.back.domain.application.controller;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.back.domain.document.support.DocumentFixture;
import com.back.global.security.LoginUser;
import com.back.support.IntegrationTest;
import com.jayway.jsonpath.JsonPath;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.transaction.support.TransactionTemplate;

@IntegrationTest
@AutoConfigureMockMvc
class ApplicationStatusTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private TransactionTemplate transactionTemplate;

    private DocumentFixture fixture;
    private Long userId;

    @BeforeEach
    void setUp(@Value("${app.storage.path}") String folder) throws Exception {
        fixture = new DocumentFixture(jdbc, folder);
        userId = fixture.createUser();
    }

    @AfterEach
    void tearDown() throws Exception {
        fixture.clean();
    }

    @Test
    @DisplayName("상태를 바꾸면 진행 기록이 한 줄 늘고, 지원 목록에도 바뀐 상태가 나온다")
    void changeStatus() throws Exception {
        Long applicationId = savedApplicationWithResume();

        String response = body(changeStatus(applicationId, "APPLIED")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.id").value(applicationId))
                .andExpect(jsonPath("$.data.status").value("APPLIED"))
                .andExpect(jsonPath("$.data.documentsLocked").value(true))
                .andExpect(jsonPath("$.data.deadlineAlertOn").value(true)));

        assertThat(statuses(response)).containsExactly("PREPARING", "APPLIED");
        assertThat(JsonPath.<Integer>read(response, "$.data.timeline[1].historyId"))
                .isPositive();
        assertThat(OffsetDateTime.parse(JsonPath.read(response, "$.data.timeline[1].changedAt")))
                .isCloseTo(OffsetDateTime.now(ZoneOffset.ofHours(9)), within(1, ChronoUnit.MINUTES));
        perform(get("/api/v1/applications"))
                .andExpect(jsonPath("$.data.items[0].status").value("APPLIED"));
    }

    @Test
    @DisplayName("순서와 관계없이 바꿀 수 있고, 진행 기록은 시간 순서로 나오며 마지막 줄에만 isCurrent 가 true 다")
    void changeStatusInAnyOrder() throws Exception {
        Long applicationId = savedApplicationWithResume();

        changeStatus(applicationId, "INTERVIEW").andExpect(status().isOk());
        changeStatus(applicationId, "APPLIED").andExpect(status().isOk());
        String response = body(changeStatus(applicationId, "INTERVIEW").andExpect(status().isOk()));

        assertThat(statuses(response)).containsExactly("PREPARING", "INTERVIEW", "APPLIED", "INTERVIEW");
        assertThat(JsonPath.<List<Boolean>>read(response, "$.data.timeline[*].isCurrent"))
                .containsExactly(false, false, false, true);
    }

    @ParameterizedTest
    @ValueSource(strings = {"PREPARING", "APPLIED"})
    @DisplayName("지금과 같은 상태로 바꾸면 409 SAME_STATUS 이고 진행 기록이 늘지 않는다")
    void sameStatus(String current) throws Exception {
        Long applicationId = savedApplicationWithResume();
        if (!current.equals("PREPARING")) {
            changeStatus(applicationId, current).andExpect(status().isOk());
        }
        int histories = historyCount(applicationId);

        changeStatus(applicationId, current)
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.error.code").value("SAME_STATUS"));

        assertThat(historyCount(applicationId)).isEqualTo(histories);
    }

    @Test
    @DisplayName("없는 지원과 다른 사용자의 지원은 404 이고 바뀌지 않는다")
    void notFound() throws Exception {
        Long othersApplicationId = savedApplicationWithResume();
        userId = fixture.createUser();

        for (Long applicationId : List.of(othersApplicationId, 999_999_999L)) {
            changeStatus(applicationId, "APPLIED")
                    .andExpect(status().isNotFound())
                    .andExpect(jsonPath("$.error.code").value("NOT_FOUND"));
        }

        assertThat(historyCount(othersApplicationId)).isEqualTo(1);
    }

    @ParameterizedTest
    @ValueSource(strings = {"{}", "{\"status\": null}", "{\"status\": \"UNKNOWN\"}"})
    @DisplayName("상태가 비었거나 없는 이름이면 400 이다")
    void invalidStatus(String json) throws Exception {
        changeStatusWith(savedApplicationWithResume(), json)
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.code").value("VALIDATION_FAILED"));
    }

    @Test
    @DisplayName("같은 요청이 동시에 두 번 오면 하나만 바뀌고 나머지는 409 SAME_STATUS 다")
    void changeStatusTogether() throws Exception {
        Long applicationId = savedApplicationWithResume();

        List<Integer> statuses = runTwiceStartingWhileApplicationIsLocked(
                applicationId,
                () -> changeStatus(applicationId, "APPLIED")
                        .andReturn()
                        .getResponse()
                        .getStatus());

        assertThat(statuses).containsExactlyInAnyOrder(200, 409);
        assertThat(historyCount(applicationId)).isEqualTo(2);
    }

    private List<Integer> runTwiceStartingWhileApplicationIsLocked(Long applicationId, Callable<Integer> request)
            throws Exception {
        try (ExecutorService executor = Executors.newFixedThreadPool(2)) {
            List<Future<Integer>> started = transactionTemplate.execute(tx -> {
                jdbc.queryForList("select id from applications where id = ? for update", applicationId);
                List<Future<Integer>> futures = List.of(executor.submit(request), executor.submit(request));
                sleepOneSecond();
                return futures;
            });
            return List.of(started.get(0).get(), started.get(1).get());
        }
    }

    private static void sleepOneSecond() {
        try {
            Thread.sleep(Duration.ofSeconds(1));
        } catch (InterruptedException e) {
            throw new IllegalStateException(e);
        }
    }

    private int historyCount(Long applicationId) {
        return jdbc.queryForObject(
                "select count(*) from application_status_histories where application_id = ?",
                Integer.class,
                applicationId);
    }

    private Long savedApplicationWithResume() throws Exception {
        Long applicationId = saveApplicationThroughApi();
        fixture.attach(
                applicationId,
                "RESUME",
                fixture.addVersion(fixture.addDocument(userId, "RESUME", "이력서"), 3, null, null));
        return applicationId;
    }

    private Long saveApplicationThroughApi() throws Exception {
        Long other = fixture.createUser();
        Long postingId = jdbc.queryForObject(
                "select posting_id from applications where id = ?",
                Long.class,
                fixture.addApplication(other, "회사", "공고", "PREPARING"));
        Integer id = JsonPath.read(
                body(perform(post("/api/v1/applications")
                                .contentType(MediaType.APPLICATION_JSON)
                                .content("{\"postingId\": %d}".formatted(postingId)))
                        .andExpect(status().isCreated())),
                "$.data.id");
        return id.longValue();
    }

    private ResultActions changeStatus(Long applicationId, String status) throws Exception {
        return changeStatusWith(applicationId, "{\"status\": \"%s\"}".formatted(status));
    }

    private ResultActions changeStatusWith(Long applicationId, String json) throws Exception {
        return perform(patch("/api/v1/applications/{id}/status", applicationId)
                .contentType(MediaType.APPLICATION_JSON)
                .content(json));
    }

    private static List<String> statuses(String response) {
        return JsonPath.read(response, "$.data.timeline[*].status");
    }

    private ResultActions perform(MockHttpServletRequestBuilder request) throws Exception {
        return mockMvc.perform(request.with(
                authentication(new UsernamePasswordAuthenticationToken(new LoginUser(userId), null, List.of()))));
    }

    private static String body(ResultActions result) throws Exception {
        return result.andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
    }
}
