package com.back.domain.schedule.dto;

import com.back.domain.schedule.entity.Schedule;
import com.back.domain.schedule.entity.ScheduleKind;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.time.LocalDate;
import java.time.LocalTime;

public record ScheduleCreateRequest(
        @NotNull(message = "일정의 종류를 골라 주세요.") ScheduleKind kind,

        @Size(max = Schedule.MAX_TITLE_LENGTH, message = "제목은 100자까지 쓸 수 있어요.")
        String title,

        @NotNull(message = "날짜를 골라 주세요.") LocalDate date,
        LocalTime startTime,
        LocalTime endTime) {}
