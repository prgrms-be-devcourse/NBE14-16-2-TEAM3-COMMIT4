package com.back.domain.schedule.controller;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.nullValue;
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
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders;

@IntegrationTest
@AutoConfigureMockMvc
class ScheduleControllerTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private JdbcTemplate jdbc;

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
    @DisplayName("추가한 일정은 현재 상태의 진행 단계 줄에 달린다")
    void add() throws Exception {
        Long applicationId = saveApplication("토스");
        changeStatus(applicationId, "INTERVIEW");

        String response = body(add(applicationId, """
                        {"kind": "INTERVIEW", "title": "1차 면접", "date": "2026-12-23", "startTime": "14:00", "endTime": "15:00"}
                        """).andExpect(status().isCreated()));

        String detail = detail(applicationId);
        assertThat(JsonPath.<List<Object>>read(detail, "$.data.timeline[0].schedules"))
                .isEmpty();
        assertThat(JsonPath.<List<Object>>read(detail, "$.data.timeline[1].schedules"))
                .containsExactly(Map.of(
                        "id", JsonPath.<Integer>read(response, "$.data.schedule.id"),
                        "kind", "INTERVIEW",
                        "title", "1차 면접",
                        "date", "2026-12-23",
                        "startTime", "14:00",
                        "endTime", "15:00",
                        "hasOverlap", false));
        assertThat(JsonPath.<Map<String, Object>>read(response, "$.data.schedule"))
                .isEqualTo(Map.of(
                        "id", JsonPath.<Integer>read(response, "$.data.schedule.id"),
                        "kind", "INTERVIEW",
                        "title", "1차 면접",
                        "date", "2026-12-23",
                        "startTime", "14:00",
                        "endTime", "15:00",
                        "historyId", JsonPath.<Integer>read(detail, "$.data.timeline[1].historyId")));
    }

    @Test
    @DisplayName("제목을 비우면 회사 이름과 종류로 채운다")
    void defaultTitle() throws Exception {
        Long applicationId = saveApplication("토스");

        assertThat(titleOf(add(applicationId, "{\"kind\": \"INTERVIEW\", \"date\": \"2026-12-23\"}")))
                .isEqualTo("토스 면접");
        assertThat(titleOf(
                        add(applicationId, "{\"kind\": \"CODING_TEST\", \"title\": null, \"date\": \"2026-12-23\"}")))
                .isEqualTo("토스 코딩 테스트");
        assertThat(titleOf(add(applicationId, "{\"kind\": \"ETC\", \"title\": \" \", \"date\": \"2026-12-23\"}")))
                .isEqualTo("토스 기타");
    }

    @Test
    @DisplayName("채운 제목이 100자를 넘으면 회사 이름의 뒤를 잘라 100자에 맞춘다")
    void defaultTitleOfLongCompanyName() throws Exception {
        Long applicationId = saveApplication("가".repeat(100));

        assertThat(titleOf(add(applicationId, "{\"kind\": \"CODING_TEST\", \"date\": \"2026-12-23\"}")))
                .isEqualTo("가".repeat(93) + " 코딩 테스트");
    }

    @Test
    @DisplayName("시간 없이도, 시작 시간만으로도 저장한다")
    void addWithoutTime() throws Exception {
        Long applicationId = saveApplication("토스");

        add(applicationId, schedule("2026-12-23", null, null))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.data.schedule.startTime").value(nullValue()))
                .andExpect(jsonPath("$.data.schedule.endTime").value(nullValue()));
        add(applicationId, schedule("2026-12-23", "14:00", null))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.data.schedule.startTime").value("14:00"))
                .andExpect(jsonPath("$.data.schedule.endTime").value(nullValue()));
    }

    @Test
    @DisplayName("시작 시간 없이 끝 시간만 넣거나 끝 시간이 시작 시간보다 늦지 않으면 400 이다")
    void addWithInvalidTime() throws Exception {
        Long applicationId = saveApplication("토스");

        for (String schedule : List.of(
                schedule("2026-12-23", null, "15:00"),
                schedule("2026-12-23", "14:00", "14:00"),
                schedule("2026-12-23", "14:00", "13:00"))) {
            add(applicationId, schedule)
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.error.code").value("VALIDATION_FAILED"));
        }
    }

    @Test
    @DisplayName("시간에 초나 소수 초가 있으면 추가할 수 없다")
    void addWithSeconds() throws Exception {
        Long applicationId = saveApplication("토스");

        for (String schedule : List.of(
                schedule("2026-12-23", "14:00:10", "14:00:50"),
                schedule("2026-12-23", "14:00", "15:00:30"),
                schedule("2026-12-23", "14:00:00.5", null))) {
            add(applicationId, schedule)
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.error.code").value("VALIDATION_FAILED"));
        }
    }

    @Test
    @DisplayName("종류나 날짜가 없거나 제목이 100자를 넘으면 400 이다")
    void addWithInvalidInput() throws Exception {
        Long applicationId = saveApplication("토스");

        for (String schedule : List.of(
                "{\"date\": \"2026-12-23\"}",
                "{\"kind\": \"ETC\"}",
                "{\"kind\": \"ETC\", \"date\": \"2026-12-23\", \"title\": \"%s\"}".formatted("가".repeat(101)))) {
            add(applicationId, schedule)
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.error.code").value("VALIDATION_FAILED"));
        }
    }

    @Test
    @DisplayName("같은 날 시간이 겹치는 내 일정이 있어도 저장하고, 겹치는 일정을 시간 순으로 알려 준다")
    void overlaps() throws Exception {
        Long applicationId = saveApplication("토스");
        Long otherApplicationId = saveApplication("카카오");
        Integer inside = addedId(applicationId, schedule("2026-12-23", "14:30", null));
        Integer before = addedId(otherApplicationId, schedule("2026-12-23", "13:00", "14:01"));
        Integer sameStart = addedId(applicationId, schedule("2026-12-23", "14:00", null));
        addedId(applicationId, schedule("2026-12-23", "13:00", "14:00"));
        addedId(applicationId, schedule("2026-12-23", "15:00", "16:00"));
        addedId(applicationId, schedule("2026-12-23", "15:00", null));

        String response = body(
                add(applicationId, schedule("2026-12-23", "14:00", "15:00")).andExpect(status().isCreated()));

        assertThat(JsonPath.<List<Integer>>read(response, "$.data.overlaps[*].id"))
                .containsExactly(before, sameStart, inside);
        assertThat(JsonPath.<Map<String, Object>>read(response, "$.data.overlaps[0]"))
                .isEqualTo(Map.of("id", before, "title", "일정", "startTime", "13:00", "endTime", "14:01"));
    }

    @Test
    @DisplayName("다른 날의 일정, 시간이 없는 일정, 다른 사용자의 일정은 겹친다고 하지 않는다")
    void noOverlaps() throws Exception {
        Long applicationId = saveApplication("토스");
        Long me = userId;
        userId = fixture.createUser();
        addedId(saveApplication("카카오"), schedule("2026-12-23", "14:00", "15:00"));
        userId = me;
        addedId(applicationId, schedule("2026-12-24", "14:00", "15:00"));
        addedId(applicationId, schedule("2026-12-23", null, null));

        add(applicationId, schedule("2026-12-23", "14:00", "15:00"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.data.overlaps").isEmpty());
        add(applicationId, schedule("2026-12-23", null, null))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.data.overlaps").isEmpty());
    }

    @Test
    @DisplayName("없는 지원과 다른 사용자의 지원에는 추가할 수 없다")
    void addToMissingApplication() throws Exception {
        Long othersApplicationId = saveApplication("토스");
        userId = fixture.createUser();

        for (Long applicationId : List.of(othersApplicationId, 999_999_999L)) {
            add(applicationId, schedule("2026-12-23", null, null))
                    .andExpect(status().isNotFound())
                    .andExpect(jsonPath("$.error.code").value("NOT_FOUND"));
        }
    }

    @Test
    @DisplayName("고칠 때 보낸 칸만 바뀌고, 달려 있던 진행 단계 줄은 그대로다")
    void update() throws Exception {
        Long applicationId = saveApplication("토스");
        Integer id = addedId(applicationId, """
                {"kind": "INTERVIEW", "title": "1차 면접", "date": "2026-12-23", "startTime": "14:00", "endTime": "15:00"}
                """);
        changeStatus(applicationId, "INTERVIEW");

        update(id, "{\"date\": \"2026-12-24\"}").andExpect(status().isOk());
        update(id, "{\"kind\": \"ETC\", \"title\": \"설명회\"}").andExpect(status().isOk());
        String response = body(update(id, "{\"endTime\": \"16:00\"}").andExpect(status().isOk()));

        String detail = detail(applicationId);
        assertThat(JsonPath.<Map<String, Object>>read(response, "$.data.schedule"))
                .isEqualTo(Map.of(
                        "id", id,
                        "kind", "ETC",
                        "title", "설명회",
                        "date", "2026-12-24",
                        "startTime", "14:00",
                        "endTime", "16:00",
                        "historyId", JsonPath.<Integer>read(detail, "$.data.timeline[0].historyId")));
        assertThat(JsonPath.<List<String>>read(detail, "$.data.timeline[0].schedules[*].title"))
                .containsExactly("설명회");
    }

    @Test
    @DisplayName("고칠 때 시간에 null 을 보내면 시간이 지워진다")
    void clearTime() throws Exception {
        Integer id = addedId(saveApplication("토스"), schedule("2026-12-23", "14:00", "15:00"));

        update(id, "{\"endTime\": null}")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.schedule.startTime").value("14:00"))
                .andExpect(jsonPath("$.data.schedule.endTime").value(nullValue()));
        update(id, "{\"startTime\": null}")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.schedule.startTime").value(nullValue()));
    }

    @Test
    @DisplayName("고칠 때 제목을 비우면 회사 이름과 종류로 다시 채우고, 종류만 바꾸면 제목은 그대로다")
    void updateTitle() throws Exception {
        Integer id = addedId(saveApplication("토스"), schedule("2026-12-23", null, null));

        update(id, "{\"kind\": \"INTERVIEW\"}")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.schedule.title").value("일정"));
        update(id, "{\"title\": null}")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.schedule.title").value("토스 면접"));
        update(id, "{\"kind\": \"CODING_TEST\", \"title\": \"\"}")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.schedule.title").value("토스 코딩 테스트"));
    }

    @Test
    @DisplayName("고친 뒤의 시간이나 제목이 규칙에 맞지 않으면 400 이고 바뀌지 않는다")
    void updateWithInvalidInput() throws Exception {
        Long applicationId = saveApplication("토스");
        Integer id = addedId(applicationId, schedule("2026-12-23", "14:00", "15:00"));

        for (String changes : List.of(
                "{\"startTime\": \"15:00\"}",
                "{\"endTime\": \"13:00\"}",
                "{\"startTime\": null}",
                "{\"startTime\": \"14:00:10\"}",
                "{\"endTime\": \"15:00:00.5\"}",
                "{\"title\": \"%s\"}".formatted("가".repeat(101)))) {
            update(id, changes)
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.error.code").value("VALIDATION_FAILED"));
        }
        assertThat(JsonPath.<Map<String, Object>>read(detail(applicationId), "$.data.timeline[0].schedules[0]"))
                .containsEntry("title", "일정")
                .containsEntry("startTime", "14:00")
                .containsEntry("endTime", "15:00");
    }

    @Test
    @DisplayName("고친 뒤의 시간으로 겹침을 다시 찾고, 자기 자신은 뺀다")
    void overlapsAfterUpdate() throws Exception {
        Long applicationId = saveApplication("토스");
        Integer otherId = addedId(applicationId, schedule("2026-12-24", "14:00", "15:00"));
        Integer id = addedId(applicationId, schedule("2026-12-23", "14:00", "15:00"));

        String response = body(update(id, "{\"date\": \"2026-12-24\"}").andExpect(status().isOk()));

        assertThat(JsonPath.<List<Integer>>read(response, "$.data.overlaps[*].id"))
                .containsExactly(otherId);
    }

    @Test
    @DisplayName("추가하면 생성 시각과 수정 시각이 한국 시간으로 채워진다")
    void timestampsOnAdd() throws Exception {
        Long applicationId = saveApplication("토스");
        LocalDateTime before = nowInKorea();

        Integer id = addedId(applicationId, schedule("2026-12-23", null, null));

        LocalDateTime after = nowInKorea();
        assertThat(timestamp(id, "created_at")).isBetween(before, after);
        assertThat(timestamp(id, "updated_at")).isBetween(before, after);
    }

    @Test
    @DisplayName("고치면 수정 시각만 바뀐다")
    void timestampsOnUpdate() throws Exception {
        Integer id = addedId(saveApplication("토스"), schedule("2026-12-23", null, null));
        LocalDateTime added = backdate(id);
        LocalDateTime before = nowInKorea();

        update(id, "{\"date\": \"2026-12-24\"}").andExpect(status().isOk());

        assertThat(timestamp(id, "created_at")).isEqualTo(added);
        assertThat(timestamp(id, "updated_at")).isBetween(before, nowInKorea());
    }

    @Test
    @DisplayName("같은 값으로 다시 저장하면 수정 시각도 그대로다")
    void timestampsOnUpdateWithoutChange() throws Exception {
        Integer id = addedId(saveApplication("토스"), schedule("2026-12-23", "14:00", "15:00"));
        LocalDateTime added = backdate(id);

        update(id, schedule("2026-12-23", "14:00", "15:00")).andExpect(status().isOk());

        assertThat(timestamp(id, "created_at")).isEqualTo(added);
        assertThat(timestamp(id, "updated_at")).isEqualTo(added);
    }

    @Test
    @DisplayName("없는 일정과 다른 사용자의 일정은 고칠 수 없다")
    void updateMissingSchedule() throws Exception {
        Integer othersId = addedId(saveApplication("토스"), schedule("2026-12-23", null, null));
        userId = fixture.createUser();

        for (Integer id : List.of(othersId, 999_999_999)) {
            update(id, "{\"date\": \"2026-12-24\"}")
                    .andExpect(status().isNotFound())
                    .andExpect(jsonPath("$.error.code").value("NOT_FOUND"));
        }
    }

    @Test
    @DisplayName("지운 일정은 지원 상세에서 사라지고 다른 일정은 남는다")
    void deleteSchedule() throws Exception {
        Long applicationId = saveApplication("토스");
        Integer id = addedId(applicationId, schedule("2026-12-23", null, null));
        Integer otherId = addedId(applicationId, schedule("2026-12-24", null, null));

        delete(id).andExpect(status().isNoContent());

        assertThat(JsonPath.<List<Integer>>read(detail(applicationId), "$.data.timeline[0].schedules[*].id"))
                .containsExactly(otherId);
    }

    @Test
    @DisplayName("없는 일정과 다른 사용자의 일정은 지울 수 없다")
    void deleteMissingSchedule() throws Exception {
        Long applicationId = saveApplication("토스");
        Integer othersId = addedId(applicationId, schedule("2026-12-23", null, null));
        Long owner = userId;
        userId = fixture.createUser();

        for (Integer id : List.of(othersId, 999_999_999)) {
            delete(id)
                    .andExpect(status().isNotFound())
                    .andExpect(jsonPath("$.error.code").value("NOT_FOUND"));
        }
        userId = owner;
        assertThat(JsonPath.<List<Integer>>read(detail(applicationId), "$.data.timeline[0].schedules[*].id"))
                .containsExactly(othersId);
    }

    @Test
    @DisplayName("지원 상세는 시간이 겹치는 일정에 겹침을 표시한다. 다른 회사 지원의 일정과 겹쳐도 그렇다")
    void hasOverlapInDetail() throws Exception {
        Long applicationId = saveApplication("토스");
        Long otherApplicationId = saveApplication("카카오");
        Integer overlapping = addedId(applicationId, schedule("2026-12-23", "14:00", "15:00"));
        Integer alone = addedId(applicationId, schedule("2026-12-23", "16:00", "17:00"));
        Integer others = addedId(otherApplicationId, schedule("2026-12-23", "14:30", null));

        assertThat(hasOverlap(applicationId)).isEqualTo(Map.of(overlapping, true, alone, false));
        assertThat(hasOverlap(otherApplicationId)).isEqualTo(Map.of(others, true));
    }

    private Map<Integer, Boolean> hasOverlap(Long applicationId) throws Exception {
        List<Map<String, Object>> schedules = JsonPath.read(detail(applicationId), "$.data.timeline[*].schedules[*]");
        return schedules.stream().collect(Collectors.toMap(schedule -> (Integer) schedule.get("id"), schedule ->
                (Boolean) schedule.get("hasOverlap")));
    }

    @Test
    @DisplayName("한쪽 일정을 고치거나 지워 겹치지 않게 되면 겹침 표시가 사라진다")
    void hasOverlapAfterChange() throws Exception {
        Long applicationId = saveApplication("토스");
        Integer id = addedId(applicationId, schedule("2026-12-23", "14:00", "15:00"));
        Integer moved = addedId(applicationId, schedule("2026-12-23", "14:30", null));

        update(moved, "{\"startTime\": \"16:00\"}").andExpect(status().isOk());

        assertThat(hasOverlap(applicationId)).isEqualTo(Map.of(id, false, moved, false));

        Integer deleted = addedId(applicationId, schedule("2026-12-23", "14:00", null));
        assertThat(hasOverlap(applicationId)).containsEntry(id, true);

        delete(deleted).andExpect(status().isNoContent());

        assertThat(hasOverlap(applicationId)).isEqualTo(Map.of(id, false, moved, false));
    }

    private Long saveApplication(String companyName) throws Exception {
        Long postingId = jdbc.queryForObject(
                "select posting_id from applications where id = ?",
                Long.class,
                fixture.addApplication(fixture.createUser(), companyName, "공고", "PREPARING"));
        Integer id = JsonPath.read(
                body(perform(post("/api/v1/applications"), "{\"postingId\": %d}".formatted(postingId))
                        .andExpect(status().isCreated())),
                "$.data.id");
        return id.longValue();
    }

    private void changeStatus(Long applicationId, String status) throws Exception {
        perform(
                        patch("/api/v1/applications/{id}/status", applicationId),
                        "{\"status\": \"%s\", \"confirmNoDocuments\": true}".formatted(status))
                .andExpect(status().isOk());
    }

    private String detail(Long applicationId) throws Exception {
        return body(perform(get("/api/v1/applications/{id}", applicationId)).andExpect(status().isOk()));
    }

    private ResultActions add(Long applicationId, String schedule) throws Exception {
        return perform(post("/api/v1/applications/{id}/schedules", applicationId), schedule);
    }

    private static String schedule(String date, String startTime, String endTime) {
        return "{\"kind\": \"ETC\", \"title\": \"일정\", \"date\": \"%s\", \"startTime\": %s, \"endTime\": %s}"
                .formatted(date, quoted(startTime), quoted(endTime));
    }

    private static String quoted(String time) {
        return time == null ? null : "\"" + time + "\"";
    }

    private ResultActions update(Integer scheduleId, String changes) throws Exception {
        return perform(patch("/api/v1/schedules/{id}", scheduleId), changes);
    }

    private ResultActions delete(Integer scheduleId) throws Exception {
        return perform(MockMvcRequestBuilders.delete("/api/v1/schedules/{id}", scheduleId));
    }

    private Integer addedId(Long applicationId, String schedule) throws Exception {
        return JsonPath.read(body(add(applicationId, schedule).andExpect(status().isCreated())), "$.data.schedule.id");
    }

    /** 시각을 돌려주는 API 가 없어 DB 에서 읽는다. */
    private LocalDateTime timestamp(Integer scheduleId, String column) {
        return jdbc.queryForObject(
                "select %s from schedules where id = ?".formatted(column), LocalDateTime.class, scheduleId);
    }

    /** 방금 만든 일정을 예전에 만든 것처럼 바꾸고 그 시각을 돌려준다. */
    private LocalDateTime backdate(Integer scheduleId) {
        LocalDateTime past = LocalDateTime.of(2026, 1, 2, 3, 4, 5);
        jdbc.update("update schedules set created_at = ?, updated_at = ? where id = ?", past, past, scheduleId);
        return past;
    }

    private static LocalDateTime nowInKorea() {
        return LocalDateTime.now(ZoneId.of("Asia/Seoul"));
    }

    private static String titleOf(ResultActions result) throws Exception {
        return JsonPath.read(body(result.andExpect(status().isCreated())), "$.data.schedule.title");
    }

    private ResultActions perform(MockHttpServletRequestBuilder request, String json) throws Exception {
        return perform(request.contentType(MediaType.APPLICATION_JSON).content(json));
    }

    private ResultActions perform(MockHttpServletRequestBuilder request) throws Exception {
        return mockMvc.perform(request.with(
                authentication(new UsernamePasswordAuthenticationToken(new LoginUser(userId), null, List.of()))));
    }

    private static String body(ResultActions result) throws Exception {
        return result.andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
    }
}
