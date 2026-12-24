package com.back.domain.notification.service;

import com.back.domain.notification.dto.NotificationSettingRequest;
import com.back.domain.notification.dto.NotificationSettingResponse;
import com.back.domain.notification.entity.NotificationSetting;
import com.back.domain.notification.entity.NotificationTiming;
import com.back.domain.notification.entity.TimingKind;
import com.back.domain.notification.repository.NotificationSettingRepository;
import com.back.domain.notification.repository.NotificationTimingRepository;
import com.back.global.exception.BusinessException;
import com.back.global.exception.ErrorCode;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class NotificationSettingService {

    private final NotificationSettingRepository settingRepository;
    private final NotificationTimingRepository timingRepository;

    public NotificationSettingResponse get(long userId) {
        NotificationSetting setting =
                settingRepository.findById(userId).orElseThrow(NotificationSettingService::withdrawn);
        List<NotificationTiming> timings = timingRepository.findByUserId(userId);
        return NotificationSettingResponse.of(
                setting, daysOf(timings, TimingKind.SCHEDULE), daysOf(timings, TimingKind.DEADLINE));
    }

    /** 보낸 값으로 모두 바꾼다. 같은 회원의 저장이 겹치면 시점 행이 섞이므로 설정 행을 잠가 한 번에 하나씩 한다. */
    @Transactional
    public NotificationSettingResponse save(long userId, NotificationSettingRequest request) {
        NotificationSetting setting =
                settingRepository.findByUserIdForUpdate(userId).orElseThrow(NotificationSettingService::withdrawn);
        setting.change(request.webEnabled(), request.recommendEnabled());

        Set<Integer> scheduleDays = Set.copyOf(request.scheduleAlertDays());
        Set<Integer> deadlineDays = Set.copyOf(request.deadlineAlertDays());
        List<NotificationTiming> saved = timingRepository.findByUserId(userId);
        replaceDays(userId, saved, TimingKind.SCHEDULE, scheduleDays);
        replaceDays(userId, saved, TimingKind.DEADLINE, deadlineDays);
        return NotificationSettingResponse.of(setting, scheduleDays, deadlineDays);
    }

    /**
     * 회원마다 며칠 전에 알릴지. 매일 도는 일정·마감 알림 발송이 쓴다. 웹 알림을 껐거나 시점을 하나도 고르지 않은 회원은 결과에 없다.
     *
     * @param userIds 알릴 일정이나 마감이 있는 회원들
     */
    public Map<Long, Set<Integer>> findAlertDays(TimingKind kind, Collection<Long> userIds) {
        if (userIds.isEmpty()) {
            return Map.of();
        }
        return timingRepository.findOfWebEnabledUsers(kind, userIds).stream()
                .collect(Collectors.groupingBy(
                        NotificationTiming::getUserId,
                        Collectors.mapping(NotificationTiming::getDaysBefore, Collectors.toSet())));
    }

    /** 달라진 시점만 지우고 넣는다. JPA 는 넣기를 지우기보다 먼저 해서, 모두 지우고 다시 넣으면 같은 키가 부딪힌다. */
    private void replaceDays(long userId, List<NotificationTiming> saved, TimingKind kind, Set<Integer> days) {
        Set<Integer> savedDays = daysOf(saved, kind);
        timingRepository.deleteAll(saved.stream()
                .filter(timing -> timing.getKind() == kind && !days.contains(timing.getDaysBefore()))
                .toList());
        timingRepository.saveAll(days.stream()
                .filter(day -> !savedDays.contains(day))
                .map(day -> new NotificationTiming(userId, kind, day))
                .toList());
    }

    private static Set<Integer> daysOf(List<NotificationTiming> timings, TimingKind kind) {
        return timings.stream()
                .filter(timing -> timing.getKind() == kind)
                .map(NotificationTiming::getDaysBefore)
                .collect(Collectors.toSet());
    }

    /** 설정은 가입할 때 만들고 탈퇴할 때 지운다. 없으면 탈퇴한 회원의 토큰이다. */
    private static BusinessException withdrawn() {
        return new BusinessException(ErrorCode.INVALID_TOKEN);
    }
}
