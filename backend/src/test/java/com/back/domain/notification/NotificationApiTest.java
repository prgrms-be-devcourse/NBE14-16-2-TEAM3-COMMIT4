package com.back.domain.notification;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.endsWith;
import static org.hamcrest.Matchers.hasSize;
import static org.hamcrest.Matchers.nullValue;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.back.domain.notification.dto.NotificationSettingRequest;
import com.back.domain.notification.entity.NotificationSetting;
import com.back.domain.notification.entity.NotificationTiming;
import com.back.domain.notification.entity.TimingKind;
import com.back.domain.notification.repository.NotificationSettingRepository;
import com.back.domain.notification.repository.NotificationTimingRepository;
import com.back.domain.notification.service.NotificationSettingService;
import com.back.global.security.LoginUser;
import com.back.support.IntegrationTest;
import com.back.support.PostingFixture;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

@IntegrationTest
@AutoConfigureMockMvc
class NotificationApiTest {

    private static final String LIST = "/api/v1/notifications";
    private static final String SETTINGS = "/api/v1/users/me/notification-settings";

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private NotificationSettingRepository settingRepository;

    @Autowired
    private NotificationTimingRepository timingRepository;

    @Autowired
    private NotificationSettingService settingService;

    private final List<Long> userIds = new ArrayList<>();
    private long me;
    private long other;

    @BeforeEach
    void setUp() {
        me = createUser();
        other = createUser();
    }

    @AfterEach
    void tearDown() {
        userIds.forEach(id -> jdbc.update("delete from users where id = ?", id));
    }

    @Test
    @DisplayName("목록은 내 알림만 최신 순으로 주고, nextCursor 를 따라가면 모두 한 번씩 나온다")
    void list() throws Exception {
        long first = notify(me, "첫째");
        long second = notify(me, "둘째");
        long third = notify(me, "셋째");
        notify(other, "남의 것");

        call(get(LIST).param("size", "2"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.items[*].id", contains((int) third, (int) second)))
                .andExpect(jsonPath("$.data.unreadCount").value(3))
                .andExpect(jsonPath("$.data.hasNext").value(true))
                .andExpect(jsonPath("$.data.nextCursor").value(String.valueOf(second)));
        call(get(LIST).param("size", "2").param("cursor", String.valueOf(second)))
                .andExpect(jsonPath("$.data.items[*].id", contains((int) first)))
                .andExpect(jsonPath("$.data.unreadCount").value(3))
                .andExpect(jsonPath("$.data.hasNext").value(false))
                .andExpect(jsonPath("$.data.nextCursor").value(nullValue()));
    }

    @Test
    @DisplayName("알림 하나는 명세 7-1 의 칸을 모두 담는다. 없는 값은 null 이다")
    void item() throws Exception {
        long id = notify(me, "새 추천 공고 3개");

        call(get(LIST))
                .andExpect(jsonPath("$.data.items", hasSize(1)))
                .andExpect(jsonPath("$.data.items[0].*", hasSize(8)))
                .andExpect(jsonPath("$.data.items[0].id").value(id))
                .andExpect(jsonPath("$.data.items[0].type").value("RECOMMEND"))
                .andExpect(jsonPath("$.data.items[0].title").value("새 추천 공고 3개"))
                .andExpect(jsonPath("$.data.items[0].body").value(nullValue()))
                .andExpect(jsonPath("$.data.items[0].applicationId").value(nullValue()))
                .andExpect(jsonPath("$.data.items[0].recommendCount").value(3))
                .andExpect(jsonPath("$.data.items[0].read").value(false))
                .andExpect(jsonPath("$.data.items[0].createdAt", endsWith("+09:00")));
    }

    @Test
    @DisplayName("알림이 없으면 빈 목록이다")
    void emptyList() throws Exception {
        call(get(LIST))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.items", hasSize(0)))
                .andExpect(jsonPath("$.data.unreadCount").value(0))
                .andExpect(jsonPath("$.data.hasNext").value(false));
    }

    @ParameterizedTest
    @CsvSource({"size,0", "size,51", "cursor,abc"})
    @DisplayName("size 가 1~50 이 아니거나 cursor 가 숫자가 아니면 400 VALIDATION_FAILED")
    void invalidPaging(String name, String value) throws Exception {
        call(get(LIST).param(name, value))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.code").value("VALIDATION_FAILED"));
    }

    @Test
    @DisplayName("읽으면 안 읽은 수가 줄고 read 가 true 가 된다. 다시 읽어도 204 이고 처음 읽은 시각이 남는다")
    void read() throws Exception {
        long id = notify(me, "읽을 것");
        notify(me, "안 읽을 것");

        call(patch(LIST + "/" + id + "/read")).andExpect(status().isNoContent());
        LocalDateTime firstReadAt = readAt(id);
        assertThat(firstReadAt).isNotNull();
        call(get(LIST + "/unread-count")).andExpect(jsonPath("$.data.count").value(1));
        call(get(LIST)).andExpect(jsonPath("$.data.items[*].read", contains(false, true)));

        call(patch(LIST + "/" + id + "/read")).andExpect(status().isNoContent());
        assertThat(readAt(id)).isEqualTo(firstReadAt);
    }

    @Test
    @DisplayName("남의 알림이나 없는 알림을 읽으면 404 이고, 남의 알림은 바뀌지 않는다")
    void readOthers() throws Exception {
        long id = notify(other, "남의 것");

        call(patch(LIST + "/" + id + "/read"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.error.code").value("NOT_FOUND"));
        call(patch(LIST + "/" + Long.MAX_VALUE + "/read")).andExpect(status().isNotFound());
        assertThat(readAt(id)).isNull();
    }

    @Test
    @DisplayName("모두 읽으면 내 알림만 읽음이 된다. 안 읽은 것이 없어도 204")
    void readAll() throws Exception {
        notify(me, "하나");
        notify(me, "둘");
        long othersId = notify(other, "남의 것");

        call(post(LIST + "/read-all")).andExpect(status().isNoContent());
        call(get(LIST + "/unread-count")).andExpect(jsonPath("$.data.count").value(0));
        assertThat(readAt(othersId)).isNull();
        call(post(LIST + "/read-all")).andExpect(status().isNoContent());
    }

    @Test
    @DisplayName("저장한 설정이 응답과 다시 보기에 그대로 나온다. 겹친 시점은 하나로, 작은 수부터 준다")
    void saveSettings() throws Exception {
        call(get(SETTINGS))
                .andExpect(jsonPath("$.data.webEnabled").value(true))
                .andExpect(jsonPath("$.data.recommendEnabled").value(false))
                .andExpect(jsonPath("$.data.scheduleAlertDays", contains(3)))
                .andExpect(jsonPath("$.data.deadlineAlertDays", contains(3)));

        for (ResultActions result :
                List.of(save("false", "true", "[7, 3, 0, 3]", "[1]").andExpect(status().isOk()), call(get(SETTINGS)))) {
            result.andExpect(jsonPath("$.data.webEnabled").value(false))
                    .andExpect(jsonPath("$.data.recommendEnabled").value(true))
                    .andExpect(jsonPath("$.data.scheduleAlertDays", contains(0, 3, 7)))
                    .andExpect(jsonPath("$.data.deadlineAlertDays", contains(1)));
        }
        assertThat(settingService.get(other).deadlineAlertDays()).containsExactly(3);
    }

    @Test
    @DisplayName("시점을 모두 빼면 빈 배열로 저장된다")
    void saveEmptyDays() throws Exception {
        save("true", "true", "[]", "[]").andExpect(status().isOk());

        call(get(SETTINGS))
                .andExpect(jsonPath("$.data.scheduleAlertDays", hasSize(0)))
                .andExpect(jsonPath("$.data.deadlineAlertDays", hasSize(0)));
    }

    @ParameterizedTest
    @ValueSource(strings = {"[2]", "[-1]", "[1, null]", "null"})
    @DisplayName("고를 수 없는 시점이면 400 과 어느 칸인지를 주고, 아무것도 바꾸지 않는다")
    void invalidDays(String days) throws Exception {
        save("false", "true", days, "[1]")
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.code").value("VALIDATION_FAILED"))
                .andExpect(jsonPath("$.error.fieldErrors[*].field", contains("scheduleAlertDays")));

        assertThat(settingService.get(me).webEnabled()).isTrue();
    }

    @Test
    @DisplayName("PUT 은 전체를 보내야 한다. 빠진 칸이 있으면 400")
    void missingFields() throws Exception {
        call(put(SETTINGS).contentType(MediaType.APPLICATION_JSON).content("{}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.fieldErrors", hasSize(4)));
    }

    @Test
    @DisplayName("같은 회원의 저장이 겹쳐도 실패하지 않고, 둘 중 하나의 값이 통째로 남는다")
    void concurrentSave() throws Exception {
        NotificationSettingRequest one = new NotificationSettingRequest(true, true, List.of(0, 1), List.of(0));
        NotificationSettingRequest two = new NotificationSettingRequest(false, false, List.of(1, 7), List.of(7));

        try (var executor = Executors.newFixedThreadPool(2)) {
            for (int round = 0; round < 20; round++) {
                CountDownLatch start = new CountDownLatch(1);
                List<Future<Object>> saves = List.of(one, two).stream()
                        .map(request -> executor.submit((Callable<Object>) () -> {
                            start.await();
                            return settingService.save(me, request);
                        }))
                        .toList();
                start.countDown();
                for (Future<Object> save : saves) {
                    save.get();
                }

                var saved = settingService.get(me);
                NotificationSettingRequest winner = saved.webEnabled() ? one : two;
                assertThat(saved.recommendEnabled()).isEqualTo(winner.recommendEnabled());
                assertThat(saved.scheduleAlertDays()).isEqualTo(winner.scheduleAlertDays());
                assertThat(saved.deadlineAlertDays()).isEqualTo(winner.deadlineAlertDays());
            }
        }
    }

    @Test
    @DisplayName("발송 쪽이 읽는 시점: 종류별로 주고, 웹 알림을 끈 회원과 시점이 없는 회원은 뺀다")
    void findAlertDays() {
        long webOff = createUser();
        long noDays = createUser();
        settingService.save(me, new NotificationSettingRequest(true, false, List.of(0, 7), List.of(1)));
        settingService.save(webOff, new NotificationSettingRequest(false, false, List.of(1), List.of(1)));
        settingService.save(noDays, new NotificationSettingRequest(true, false, List.of(), List.of()));

        assertThat(settingService.findAlertDays(TimingKind.SCHEDULE, List.of(me, webOff, noDays)))
                .isEqualTo(Map.of(me, Set.of(0, 7)));
        assertThat(settingService.findAlertDays(TimingKind.DEADLINE, List.of(me, other)))
                .isEqualTo(Map.of(me, Set.of(1), other, Set.of(3)));
        assertThat(settingService.findAlertDays(TimingKind.DEADLINE, List.of())).isEmpty();
    }

    @Test
    @DisplayName("탈퇴한 회원의 토큰으로 설정을 부르면 401 INVALID_TOKEN")
    void withdrawn() throws Exception {
        jdbc.update("delete from users where id = ?", me);

        call(get(SETTINGS))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.error.code").value("INVALID_TOKEN"));
        save("true", "true", "[]", "[]").andExpect(status().isUnauthorized());
    }

    @Test
    @DisplayName("로그인하지 않으면 401 LOGIN_REQUIRED")
    void loginRequired() throws Exception {
        for (MockHttpServletRequestBuilder request : List.of(
                get(LIST),
                get(LIST + "/unread-count"),
                patch(LIST + "/1/read"),
                post(LIST + "/read-all"),
                get(SETTINGS))) {
            mockMvc.perform(request)
                    .andExpect(status().isUnauthorized())
                    .andExpect(jsonPath("$.error.code").value("LOGIN_REQUIRED"));
        }
    }

    private long createUser() {
        long id = PostingFixture.insertUser(jdbc, UUID.randomUUID() + "@example.com");
        settingRepository.save(NotificationSetting.initial(id, false));
        timingRepository.saveAll(NotificationTiming.initial(id));
        userIds.add(id);
        return id;
    }

    private long notify(long userId, String title) {
        jdbc.update(
                "insert into notifications (user_id, type, title, recommend_count) values (?, 'RECOMMEND', ?, 3)",
                userId,
                title);
        return jdbc.queryForObject("select max(id) from notifications where user_id = ?", Long.class, userId);
    }

    private LocalDateTime readAt(long id) {
        return jdbc.queryForObject("select read_at from notifications where id = ?", LocalDateTime.class, id);
    }

    private ResultActions save(String web, String recommend, String scheduleDays, String deadlineDays)
            throws Exception {
        return call(put(SETTINGS).contentType(MediaType.APPLICATION_JSON).content("""
                        {"webEnabled": %s, "recommendEnabled": %s, "scheduleAlertDays": %s, "deadlineAlertDays": %s}
                        """.formatted(
                        web, recommend, scheduleDays, deadlineDays)));
    }

    private ResultActions call(MockHttpServletRequestBuilder request) throws Exception {
        return mockMvc.perform(request.with(
                authentication(new UsernamePasswordAuthenticationToken(new LoginUser(me), null, List.of()))));
    }
}
