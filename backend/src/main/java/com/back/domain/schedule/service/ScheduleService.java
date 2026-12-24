package com.back.domain.schedule.service;

import com.back.domain.application.entity.Application;
import com.back.domain.application.entity.ApplicationStatusHistory;
import com.back.domain.application.repository.ApplicationStatusHistoryRepository;
import com.back.domain.schedule.dto.ScheduleCreateRequest;
import com.back.domain.schedule.dto.ScheduleResponse;
import com.back.domain.schedule.dto.ScheduleUpdateRequest;
import com.back.domain.schedule.entity.Schedule;
import com.back.domain.schedule.entity.ScheduleKind;
import com.back.domain.schedule.repository.ScheduleRepository;
import com.back.global.exception.BusinessException;
import com.back.global.exception.ErrorCode;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.temporal.ChronoUnit;
import java.util.Objects;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

@Service
@RequiredArgsConstructor
@Transactional
public class ScheduleService {

    private final ScheduleRepository scheduleRepository;
    private final ApplicationStatusHistoryRepository historyRepository;

    public ScheduleResponse add(Long userId, Long applicationId, ScheduleCreateRequest request) {
        ApplicationStatusHistory current = historyRepository
                .findCurrent(applicationId, userId)
                .orElseThrow(() -> new BusinessException(ErrorCode.NOT_FOUND));
        checkTime(request.startTime(), request.endTime());
        Schedule schedule = scheduleRepository.save(new Schedule(
                current,
                request.kind(),
                titleOrDefault(request.title(), current.getApplication(), request.kind()),
                request.date(),
                request.startTime(),
                request.endTime()));
        return ScheduleResponse.of(schedule, scheduleRepository.findOverlaps(schedule.getId()));
    }

    public ScheduleResponse update(Long userId, Long scheduleId, ScheduleUpdateRequest request) {
        Schedule schedule = scheduleRepository
                .findByIdAndApplicationUserId(scheduleId, userId)
                .orElseThrow(() -> new BusinessException(ErrorCode.NOT_FOUND));
        ScheduleKind kind = Objects.requireNonNullElse(request.getKind(), schedule.getKind());
        String title = request.getTitle() == null
                ? schedule.getTitle()
                : titleOrDefault(request.getTitle().orElse(null), schedule.getApplication(), kind);
        LocalDate date = Objects.requireNonNullElse(request.getDate(), schedule.getDate());
        LocalTime startTime = request.getStartTime() == null
                ? schedule.getStartTime()
                : request.getStartTime().orElse(null);
        LocalTime endTime = request.getEndTime() == null
                ? schedule.getEndTime()
                : request.getEndTime().orElse(null);
        checkTime(startTime, endTime);
        schedule.change(kind, title, date, startTime, endTime);
        return ScheduleResponse.of(schedule, scheduleRepository.findOverlaps(scheduleId));
    }

    public void delete(Long userId, Long scheduleId) {
        if (scheduleRepository.deleteByIdAndUserId(scheduleId, userId) == 0) {
            throw new BusinessException(ErrorCode.NOT_FOUND);
        }
    }

    private static void checkTime(LocalTime startTime, LocalTime endTime) {
        if (hasSeconds(startTime) || hasSeconds(endTime)) {
            throw new BusinessException(ErrorCode.INVALID_INPUT, "시간은 분 단위로 넣어 주세요.");
        }
        if (endTime != null && (startTime == null || !endTime.isAfter(startTime))) {
            throw new BusinessException(ErrorCode.INVALID_INPUT, "끝 시간은 시작 시간과 함께, 시작 시간보다 늦게 넣어 주세요.");
        }
    }

    private static boolean hasSeconds(LocalTime time) {
        return time != null && !time.equals(time.truncatedTo(ChronoUnit.MINUTES));
    }

    private static String titleOrDefault(String title, Application application, ScheduleKind kind) {
        if (StringUtils.hasText(title)) {
            return title;
        }
        String company = application.getPosting().getCompany().getName();
        String suffix = " " + kind.getLabel();
        int companyLength = Math.min(company.length(), Schedule.MAX_TITLE_LENGTH - suffix.length());
        return company.substring(0, companyLength) + suffix;
    }
}
