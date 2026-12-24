package com.back.domain.schedule.dto;

import com.back.domain.schedule.entity.Schedule;
import com.back.domain.schedule.entity.ScheduleKind;
import com.fasterxml.jackson.annotation.JsonFormat;
import java.time.LocalDate;
import java.time.LocalTime;
import java.util.List;

public record ScheduleResponse(SavedSchedule schedule, List<Overlap> overlaps) {

    public static ScheduleResponse of(Schedule schedule, List<Schedule> overlaps) {
        return new ScheduleResponse(
                new SavedSchedule(
                        schedule.getId(),
                        schedule.getKind(),
                        schedule.getTitle(),
                        schedule.getDate(),
                        schedule.getStartTime(),
                        schedule.getEndTime(),
                        schedule.getStatusHistory().getId()),
                overlaps.stream()
                        .map(overlap -> new Overlap(
                                overlap.getId(), overlap.getTitle(), overlap.getStartTime(), overlap.getEndTime()))
                        .toList());
    }

    public record SavedSchedule(
            Long id,
            ScheduleKind kind,
            String title,
            LocalDate date,
            @JsonFormat(pattern = "HH:mm") LocalTime startTime,
            @JsonFormat(pattern = "HH:mm") LocalTime endTime,
            Long historyId) {}

    public record Overlap(
            Long id,
            String title,
            @JsonFormat(pattern = "HH:mm") LocalTime startTime,
            @JsonFormat(pattern = "HH:mm") LocalTime endTime) {}
}
