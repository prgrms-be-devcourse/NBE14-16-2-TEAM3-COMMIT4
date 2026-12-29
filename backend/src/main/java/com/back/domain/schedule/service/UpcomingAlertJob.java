package com.back.domain.schedule.service;

import com.back.domain.application.entity.Application;
import com.back.domain.application.repository.ApplicationRepository;
import com.back.domain.notification.entity.NotificationTiming;
import com.back.domain.notification.entity.TimingKind;
import com.back.domain.notification.event.NotificationEvent;
import com.back.domain.notification.event.NotificationEvent.DeadlineUpcoming;
import com.back.domain.notification.event.NotificationEvent.ScheduleUpcoming;
import com.back.domain.notification.service.NotificationSettingService;
import com.back.domain.posting.entity.JobPosting;
import com.back.domain.schedule.entity.Schedule;
import com.back.domain.schedule.repository.ScheduleRepository;
import com.back.domain.schedule.repository.SentAlertRepository;
import com.back.domain.schedule.repository.SentAlertRepository.AlertKey;
import java.time.Clock;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Map;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionOperations;

/**
 * 매일 오전 7시에 회원이 고른 시점(당일, 1일, 3일, 7일 전)이 된 일정과 담은 공고의 마감을 알린다.
 *
 * <p>중간에 끊기면 남은 알림을 보내도록 7시 50분까지 10분마다 다시 돈다. 7시 뒤에 만들거나 고친 일정과 7시 뒤에 담은 공고는 알리지 않는다.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class UpcomingAlertJob {

    private static final LocalTime START_TIME = LocalTime.of(7, 0);

    private final ScheduleRepository scheduleRepository;
    private final ApplicationRepository applicationRepository;
    private final NotificationSettingService notificationSettingService;
    private final ApplicationEventPublisher eventPublisher;
    private final SentAlertRepository sentAlertRepository;
    private final TransactionOperations transaction;
    private final Clock clock;

    // @Transactional 을 붙이지 않는다. 알림마다 따로 저장해야 한 건의 실패가 나머지를 취소하지 않는다.
    @Scheduled(cron = "0 0/10 7 * * *", zone = "Asia/Seoul")
    public void run() {
        LocalDate today = LocalDate.now(clock);
        LocalDateTime startedAt = today.atTime(START_TIME);
        List<LocalDate> dates =
                NotificationTiming.SELECTABLE_DAYS.stream().map(today::plusDays).toList();
        publish(
                TimingKind.SCHEDULE,
                scheduleRepository.findAlertTargets(dates, startedAt).stream()
                        .map(schedule -> alertOf(schedule, today))
                        .toList());
        publish(
                TimingKind.DEADLINE,
                applicationRepository.findDeadlineAlertTargets(dates, startedAt).stream()
                        .map(application -> alertOf(application, today))
                        .toList());
    }

    private void publish(TimingKind kind, List<Alert> alerts) {
        Map<Long, Set<Integer>> alertDays = notificationSettingService.findAlertDays(
                kind, alerts.stream().map(alert -> alert.event().userId()).toList());
        for (Alert alert : alerts) {
            if (alertDays
                    .getOrDefault(alert.event().userId(), Set.of())
                    .contains(alert.key().daysBefore())) {
                send(alert);
            }
        }
    }

    /** 보낸 기록과 알림을 함께 저장한다. 알림을 저장하지 못하면 기록도 취소되어 다시 돌 때 보낸다. */
    private void send(Alert alert) {
        try {
            transaction.executeWithoutResult(status -> {
                if (sentAlertRepository.saveIfAbsent(alert.key(), alert.applicationId(), LocalDateTime.now(clock))) {
                    eventPublisher.publishEvent(alert.event());
                }
            });
        } catch (RuntimeException e) {
            log.warn(
                    "다가온 일정, 마감 알림 저장 실패 key={} error={}",
                    alert.key(),
                    e.getClass().getName());
        }
    }

    private static Alert alertOf(Schedule schedule, LocalDate today) {
        Application application = schedule.getApplication();
        int daysBefore = daysBetween(today, schedule.getDate());
        return new Alert(
                new AlertKey(TimingKind.SCHEDULE, schedule.getId(), schedule.getDate(), daysBefore),
                application.getId(),
                new ScheduleUpcoming(
                        application.getUserId(),
                        application.getId(),
                        schedule.getTitle(),
                        schedule.getDate(),
                        schedule.getStartTime(),
                        daysBefore));
    }

    private static Alert alertOf(Application application, LocalDate today) {
        JobPosting posting = application.getPosting();
        int daysBefore = daysBetween(today, posting.getDeadline());
        return new Alert(
                new AlertKey(TimingKind.DEADLINE, application.getId(), posting.getDeadline(), daysBefore),
                application.getId(),
                new DeadlineUpcoming(
                        application.getUserId(),
                        application.getId(),
                        posting.getCompany().getName(),
                        posting.getTitle(),
                        posting.getDeadline(),
                        daysBefore));
    }

    private static int daysBetween(LocalDate today, LocalDate date) {
        return (int) ChronoUnit.DAYS.between(today, date);
    }

    private record Alert(AlertKey key, long applicationId, NotificationEvent event) {}
}
