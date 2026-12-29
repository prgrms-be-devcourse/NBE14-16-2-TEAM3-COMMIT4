package com.back.domain.schedule.dto;

import com.back.domain.application.entity.ApplicationStatus;
import com.back.domain.posting.repository.PostingDeadline;
import com.back.domain.schedule.entity.Schedule;
import com.back.domain.schedule.entity.ScheduleKind;
import com.fasterxml.jackson.annotation.JsonFormat;
import java.time.LocalDate;
import java.time.LocalTime;
import java.util.List;

public record CalendarResponse(List<Event> events) {

    public enum EventType {
        SCHEDULE,
        DEADLINE
    }

    public record Event(
            EventType type,
            CalendarLayer layer,
            LocalDate date,
            @JsonFormat(pattern = "HH:mm") LocalTime startTime,
            @JsonFormat(pattern = "HH:mm") LocalTime endTime,
            String title,
            ScheduleKind scheduleKind,
            Long applicationId,
            Long postingId,
            ApplicationStatus applicationStatus,
            Boolean hasOverlap) {

        public static Event from(Schedule schedule, Boolean hasOverlap) {
            return new Event(
                    EventType.SCHEDULE,
                    CalendarLayer.MY,
                    schedule.getDate(),
                    schedule.getStartTime(),
                    schedule.getEndTime(),
                    schedule.getTitle(),
                    schedule.getKind(),
                    schedule.getApplication().getId(),
                    schedule.getApplication().getPosting().getId(),
                    null,
                    hasOverlap);
        }

        public static Event of(PostingDeadline deadline, CalendarLayer layer) {
            return new Event(
                    EventType.DEADLINE,
                    layer,
                    deadline.date(),
                    null,
                    null,
                    deadline.companyName() + " " + deadline.title(),
                    null,
                    deadline.applicationId(),
                    deadline.postingId(),
                    deadline.applicationStatus(),
                    null);
        }
    }
}
