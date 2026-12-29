package com.back.domain.schedule.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.back.domain.application.repository.ApplicationRepository;
import com.back.domain.document.support.DocumentFixture;
import com.back.domain.notification.dto.NotificationSettingRequest;
import com.back.domain.notification.entity.NotificationSetting;
import com.back.domain.notification.entity.NotificationTiming;
import com.back.domain.notification.event.NotificationEvent.ScheduleUpcoming;
import com.back.domain.notification.repository.NotificationSettingRepository;
import com.back.domain.notification.service.NotificationSettingService;
import com.back.domain.schedule.repository.ScheduleRepository;
import com.back.domain.schedule.repository.SentAlertRepository;
import com.back.global.security.LoginUser;
import com.back.support.IntegrationTest;
import com.jayway.jsonpath.JsonPath;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.stream.Stream;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.scheduling.support.CronExpression;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.transaction.support.TransactionOperations;

/** 오늘을 한국 시간 2031-03-10 으로 고정하고 작업을 돌린 뒤, 회원이 보는 알림 목록으로 확인한다. */
@IntegrationTest
@AutoConfigureMockMvc
class UpcomingAlertJobTest {

    private static final ZoneId SEOUL = ZoneId.of("Asia/Seoul");
    // UTC 로는 아직 3월 9일이다
    private static final Clock CLOCK = Clock.fixed(Instant.parse("2031-03-09T22:00:00Z"), SEOUL);

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private NotificationSettingRepository settingRepository;

    @Autowired
    private NotificationSettingService settingService;

    @Autowired
    private ScheduleRepository scheduleRepository;

    @Autowired
    private ApplicationRepository applicationRepository;

    @Autowired
    private ApplicationEventPublisher eventPublisher;

    @Autowired
    private SentAlertRepository sentAlertRepository;

    @Autowired
    private TransactionOperations transaction;

    private DocumentFixture fixture;
    private Long userId;

    @BeforeEach
    void setUp(@Value("${app.storage.path}") String folder) throws Exception {
        fixture = new DocumentFixture(jdbc, folder);
        userId = fixture.createUser();
        settingRepository.save(NotificationSetting.initial(userId, false));
    }

    @AfterEach
    void tearDown() throws Exception {
        fixture.clean();
    }

    @Test
    @DisplayName("고른 시점에 해당하는 일정만 알린다")
    void schedulesOnChosenDays() throws Exception {
        alertDays(List.of(0, 3), List.of());
        Long applicationId = saveApplication("토스");
        addSchedule(applicationId, "어제", "2031-03-09");
        addSchedule(applicationId, "당일", "2031-03-10");
        addSchedule(applicationId, "1일 전", "2031-03-11");
        addSchedule(applicationId, "2일 전", "2031-03-12");
        addSchedule(applicationId, "3일 전", "2031-03-13");
        addSchedule(applicationId, "7일 전", "2031-03-17");

        job().run();

        String notifications = notifications();
        assertThat(titles(notifications)).containsExactlyInAnyOrder("당일", "3일 전");
        assertThat(JsonPath.<List<String>>read(notifications, "$.data.items[?(@.title == '3일 전')].body"))
                .containsExactly("3월 13일 (목) 14:00 · 3일 전");
        assertThat(JsonPath.<List<String>>read(notifications, "$.data.items[*].type"))
                .containsOnly("SCHEDULE");
        assertThat(JsonPath.<List<Integer>>read(notifications, "$.data.items[*].applicationId"))
                .containsOnly(applicationId.intValue());
    }

    @Test
    @DisplayName("마감은 마감 시점으로, 일정은 일정 시점으로 따로 알린다")
    void deadlinesOnChosenDays() throws Exception {
        alertDays(List.of(7), List.of(1));
        Long tomorrow = saveApplication("토스", "2031-03-11");
        saveApplication("당근", "2031-03-10");
        saveApplication("배민", "2031-03-17");
        saveApplication("상시채용", null);
        addSchedule(tomorrow, "1일 전 일정", "2031-03-11");
        addSchedule(tomorrow, "7일 전 일정", "2031-03-17");

        job().run();

        String notifications = notifications();
        assertThat(titles(notifications)).containsExactlyInAnyOrder("토스 공고 마감 1일 전", "7일 전 일정");
        assertThat(JsonPath.<List<Map<String, Object>>>read(notifications, "$.data.items[?(@.type == 'DEADLINE')]"))
                .singleElement()
                .satisfies(deadline -> assertThat(deadline)
                        .containsEntry("body", "백엔드 개발자 · 3월 11일 (화)")
                        .containsEntry("applicationId", tomorrow.intValue()));
    }

    // 보낸 기록의 CHECK 에 없는 시점은 INSERT IGNORE 가 오류 없이 건너뛰어 알림이 나가지 않는다
    @Test
    @DisplayName("고를 수 있는 시점은 일정도 마감도 모두 알린다")
    void everySelectableDay() throws Exception {
        List<Integer> days = List.copyOf(NotificationTiming.SELECTABLE_DAYS);
        alertDays(days, days);
        for (int day : days) {
            String date = LocalDate.now(CLOCK).plusDays(day).toString();
            addSchedule(saveApplication("토스", date), day + "일 전 일정", date);
        }

        job().run();

        assertThat(titles(notifications())).hasSize(days.size() * 2);
    }

    @Test
    @DisplayName("마감 알림을 끈 지원은 마감은 알리지 않고 일정은 알린다")
    void deadlineAlertOff() throws Exception {
        alertDays(List.of(3), List.of(3));
        Long off = saveApplication("토스", "2031-03-13");
        saveApplication("당근", "2031-03-13");
        addSchedule(off, "토스 면접", "2031-03-13");
        perform(patch("/api/v1/applications/{id}", off), "{\"deadlineAlertOn\": false}")
                .andExpect(status().isOk());

        job().run();

        assertThat(titles(notifications())).containsExactlyInAnyOrder("당근 공고 마감 3일 전", "토스 면접");
    }

    @Test
    @DisplayName("최종 합격과 불합격인 지원은 일정도 마감도 알리지 않는다")
    void finishedApplications() throws Exception {
        alertDays(List.of(3), List.of(3));
        for (String status : List.of("PREPARING", "APPLIED", "DOC_PASSED", "INTERVIEW", "FINAL_PASSED", "REJECTED")) {
            Long applicationId = saveApplication(status, "2031-03-13");
            addSchedule(applicationId, status + " 일정", "2031-03-13");
            if (!status.equals("PREPARING")) {
                changeStatus(applicationId, status);
            }
        }

        job().run();

        assertThat(titles(notifications()))
                .containsExactlyInAnyOrder(
                        "PREPARING 일정",
                        "APPLIED 일정",
                        "DOC_PASSED 일정",
                        "INTERVIEW 일정",
                        "PREPARING 공고 마감 3일 전",
                        "APPLIED 공고 마감 3일 전",
                        "DOC_PASSED 공고 마감 3일 전",
                        "INTERVIEW 공고 마감 3일 전");
    }

    @Test
    @DisplayName("같은 날 두 번 돌아도 한 번만 알리고, 내용이 같은 일정이 둘이면 둘 다 알린다")
    void runTwice() throws Exception {
        alertDays(List.of(3), List.of(3));
        Long applicationId = saveApplication("토스", "2031-03-13");
        addSchedule(applicationId, "면접", "2031-03-13");
        addSchedule(applicationId, "면접", "2031-03-13");

        job().run();
        job().run();

        assertThat(titles(notifications())).containsExactlyInAnyOrder("면접", "면접", "토스 공고 마감 3일 전");
    }

    @Test
    @DisplayName("한 건을 저장하지 못해도 나머지는 알리고, 다시 돌면 못 보낸 것만 알린다")
    void failureOfOne() throws Exception {
        alertDays(List.of(3), List.of(3));
        Long applicationId = saveApplication("토스", "2031-03-13");
        addSchedule(applicationId, "실패할 면접", "2031-03-13");
        addSchedule(applicationId, "다음 면접", "2031-03-13");
        ApplicationEventPublisher failing = event -> {
            if (event instanceof ScheduleUpcoming schedule
                    && schedule.scheduleTitle().equals("실패할 면접")) {
                throw new DataIntegrityViolationException("저장 실패");
            }
            eventPublisher.publishEvent(event);
        };

        job(failing).run();

        assertThat(titles(notifications())).containsExactlyInAnyOrder("다음 면접", "토스 공고 마감 3일 전");

        job().run();

        assertThat(titles(notifications())).containsExactlyInAnyOrder("실패할 면접", "다음 면접", "토스 공고 마감 3일 전");
    }

    @Test
    @DisplayName("알림을 저장하기 직전에 서버가 꺼져도 남은 알림이 그날 아침에 한 번씩 나간다")
    void resumesAfterCrash() throws Exception {
        alertDays(List.of(3), List.of(3));
        Long applicationId = saveApplication("토스", "2031-03-13");
        addSchedule(applicationId, "코딩 테스트", "2031-03-13");
        addSchedule(applicationId, "면접", "2031-03-13");
        ApplicationEventPublisher crashing = event -> {
            if (event instanceof ScheduleUpcoming schedule
                    && schedule.scheduleTitle().equals("면접")) {
                throw new Error("서버 꺼짐");
            }
            eventPublisher.publishEvent(event);
        };
        List<ZonedDateTime> runs = runsOn(LocalDate.of(2031, 3, 10));

        assertThatThrownBy(() -> job(runs.getFirst(), crashing).run()).hasMessage("서버 꺼짐");
        for (ZonedDateTime run : runs.subList(1, runs.size())) {
            job(run, eventPublisher).run();
        }

        assertThat(titles(notifications())).containsExactlyInAnyOrder("코딩 테스트", "면접", "토스 공고 마감 3일 전");
    }

    @Test
    @DisplayName("서버 여러 대가 동시에 돌아도 알림은 한 번씩만 나간다")
    void runsOnSeveralServers() throws Exception {
        alertDays(List.of(3), List.of(3));
        Long applicationId = saveApplication("토스", "2031-03-13");
        addSchedule(applicationId, "코딩 테스트", "2031-03-13");
        addSchedule(applicationId, "면접", "2031-03-13");
        CyclicBarrier together = new CyclicBarrier(4);

        try (ExecutorService servers = Executors.newFixedThreadPool(4)) {
            List<Future<Void>> runs = servers.invokeAll(Collections.nCopies(4, () -> {
                together.await(10, TimeUnit.SECONDS);
                job().run();
                return null;
            }));
            for (Future<Void> run : runs) {
                run.get();
            }
        }

        assertThat(titles(notifications())).containsExactlyInAnyOrder("코딩 테스트", "면접", "토스 공고 마감 3일 전");
    }

    @Test
    @DisplayName("7시 뒤에 만들거나 고친 일정과 7시 뒤에 담은 공고는 다시 돌 때 알리지 않는다")
    void skipsChangesAfterSeven() throws Exception {
        alertDays(List.of(3), List.of(3));
        Long before = saveApplication("토스", "2031-03-13");
        Long after = saveApplication("카카오", "2031-03-13");
        savedAt(before, "2031-03-10 06:59:59");
        savedAt(after, "2031-03-10 07:05:00");
        addSchedule(before, "7시 전", "2031-03-13", "2031-03-10 06:59:59", "2031-03-10 06:59:59");
        addSchedule(before, "7시 뒤에 만듦", "2031-03-13", "2031-03-10 07:05:00", "2031-03-10 07:05:00");
        addSchedule(before, "7시 뒤에 고침", "2031-03-13", "2031-03-01 12:00:00", "2031-03-10 07:05:00");

        job(ZonedDateTime.of(2031, 3, 10, 7, 10, 0, 0, SEOUL), eventPublisher).run();

        assertThat(titles(notifications())).containsExactlyInAnyOrder("7시 전", "토스 공고 마감 3일 전");
    }

    @Test
    @DisplayName("지원을 지우면 그 지원의 보낸 기록만 지워진다")
    void deletesSentAlertsWithApplication() throws Exception {
        alertDays(List.of(3), List.of(3));
        Long deleted = saveApplication("토스", "2031-03-13");
        Long kept = saveApplication("당근", "2031-03-13");
        addSchedule(deleted, "면접", "2031-03-13");
        job().run();
        assertThat(sentAlertCount(deleted)).isEqualTo(2);

        perform(delete("/api/v1/applications/{id}", deleted)).andExpect(status().isNoContent());

        assertThat(sentAlertCount(deleted)).isZero();
        assertThat(sentAlertCount(kept)).isEqualTo(1);
    }

    @Test
    @DisplayName("한국 시간 오전 7시부터 7시 50분까지 10분마다 돈다")
    void scheduledFromSevenInKorea() throws Exception {
        assertThat(runsOn(LocalDate.of(2031, 3, 10)))
                .extracting(ZonedDateTime::toLocalTime)
                .containsExactly(
                        LocalTime.of(7, 0),
                        LocalTime.of(7, 10),
                        LocalTime.of(7, 20),
                        LocalTime.of(7, 30),
                        LocalTime.of(7, 40),
                        LocalTime.of(7, 50));
    }

    /** 그날(한국 시간) 예약된 실행 시각. */
    private static List<ZonedDateTime> runsOn(LocalDate date) throws Exception {
        Scheduled scheduled = UpcomingAlertJob.class.getMethod("run").getAnnotation(Scheduled.class);
        CronExpression cron = CronExpression.parse(scheduled.cron());
        ZonedDateTime beforeMidnight =
                date.atStartOfDay(ZoneId.of(scheduled.zone())).minusSeconds(1);
        return Stream.iterate(cron.next(beforeMidnight), cron::next)
                .map(run -> run.withZoneSameInstant(SEOUL))
                .takeWhile(run -> run.toLocalDate().equals(date))
                .toList();
    }

    private UpcomingAlertJob job() {
        return job(eventPublisher);
    }

    private UpcomingAlertJob job(ApplicationEventPublisher publisher) {
        return job(ZonedDateTime.now(CLOCK), publisher);
    }

    private UpcomingAlertJob job(ZonedDateTime now, ApplicationEventPublisher publisher) {
        return new UpcomingAlertJob(
                scheduleRepository,
                applicationRepository,
                settingService,
                publisher,
                sentAlertRepository,
                transaction,
                Clock.fixed(now.toInstant(), SEOUL));
    }

    private void alertDays(List<Integer> scheduleDays, List<Integer> deadlineDays) {
        settingService.save(userId, new NotificationSettingRequest(true, false, scheduleDays, deadlineDays));
    }

    private Long saveApplication(String companyName) throws Exception {
        return saveApplication(companyName, null);
    }

    /** 공고를 담는다. 공고는 fixture 가 다른 회원의 지원과 함께 만든다. */
    private Long saveApplication(String companyName, String deadline) throws Exception {
        Long postingId = jdbc.queryForObject(
                "select posting_id from applications where id = ?",
                Long.class,
                fixture.addApplication(fixture.createUser(), companyName, "백엔드 개발자", "PREPARING"));
        jdbc.update("update job_postings set deadline = ? where id = ?", deadline, postingId);
        String response = body(perform(post("/api/v1/applications"), "{\"postingId\": %d}".formatted(postingId))
                .andExpect(status().isCreated()));
        return JsonPath.<Integer>read(response, "$.data.id").longValue();
    }

    private void addSchedule(Long applicationId, String title, String date) throws Exception {
        perform(
                        post("/api/v1/applications/{id}/schedules", applicationId),
                        "{\"kind\": \"INTERVIEW\", \"title\": \"%s\", \"date\": \"%s\", \"startTime\": \"14:00\"}"
                                .formatted(title, date))
                .andExpect(status().isCreated());
    }

    private void addSchedule(Long applicationId, String title, String date, String createdAt, String updatedAt)
            throws Exception {
        addSchedule(applicationId, title, date);
        jdbc.update(
                "update schedules set created_at = ?, updated_at = ? where application_id = ? and title = ?",
                createdAt,
                updatedAt,
                applicationId,
                title);
    }

    private void savedAt(Long applicationId, String createdAt) {
        jdbc.update("update applications set created_at = ? where id = ?", createdAt, applicationId);
    }

    private void changeStatus(Long applicationId, String status) throws Exception {
        perform(
                        patch("/api/v1/applications/{id}/status", applicationId),
                        "{\"status\": \"%s\", \"confirmNoDocuments\": true}".formatted(status))
                .andExpect(status().isOk());
    }

    private int sentAlertCount(Long applicationId) {
        return jdbc.queryForObject(
                "select count(*) from sent_upcoming_alerts where application_id = ?", Integer.class, applicationId);
    }

    private String notifications() throws Exception {
        return body(perform(get("/api/v1/notifications")).andExpect(status().isOk()));
    }

    private static List<String> titles(String notifications) {
        return JsonPath.read(notifications, "$.data.items[*].title");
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
