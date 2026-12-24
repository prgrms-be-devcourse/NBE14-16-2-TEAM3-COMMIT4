package com.back.domain.schedule.service;

import com.back.domain.application.entity.Application;
import com.back.domain.application.entity.ApplicationStatusHistory;
import com.back.domain.application.repository.ApplicationStatusHistoryRepository;
import com.back.domain.schedule.dto.ScheduleCreateRequest;
import com.back.domain.schedule.dto.ScheduleResponse;
import com.back.domain.schedule.entity.Schedule;
import com.back.domain.schedule.entity.ScheduleKind;
import com.back.domain.schedule.repository.ScheduleRepository;
import com.back.global.exception.BusinessException;
import com.back.global.exception.ErrorCode;
import java.time.LocalTime;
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

    private static void checkTime(LocalTime startTime, LocalTime endTime) {
        if (endTime != null && (startTime == null || !endTime.isAfter(startTime))) {
            throw new BusinessException(ErrorCode.INVALID_INPUT, "끝 시간은 시작 시간과 함께, 시작 시간보다 늦게 넣어 주세요.");
        }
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
