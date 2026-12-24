package com.back.domain.home.dto;

import com.back.domain.application.entity.ApplicationStatus;
import com.back.domain.posting.dto.PostingSummaryResponse;
import com.back.domain.schedule.dto.CalendarResponse.Event;
import com.back.domain.schedule.dto.CalendarResponse.EventType;
import com.back.domain.schedule.entity.ScheduleKind;
import com.fasterxml.jackson.annotation.JsonFormat;
import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.LocalTime;
import java.util.List;
import java.util.Map;

public record HomeResponse(
        String nickname,
        boolean isFirstVisit,
        Headline headline,
        Onboarding onboarding,
        Summary summary,
        List<Day> week,
        List<UpcomingItem> upcoming,
        Map<ApplicationStatus, Long> statusCounts,
        Recommendations recommendations) {

    public record Headline(NextItem nextItem, int weekCount, int todayCount) {}

    public record NextItem(
            EventType type,
            LocalDate date,
            @JsonFormat(pattern = "HH:mm") LocalTime startTime,
            String title,
            Long applicationId) {

        public static NextItem from(Event event) {
            return new NextItem(event.type(), event.date(), event.startTime(), event.title(), event.applicationId());
        }
    }

    public record Onboarding(boolean show, List<Step> steps, int doneCount) {}

    public record Step(StepKey key, boolean done, BlockedReason blockedReason) {}

    public enum StepKey {
        UPLOAD_RESUME,
        CAREER_PROFILE,
        SAVE_POSTING,
        ADD_SCHEDULE
    }

    public enum BlockedReason {
        NO_SAVED_POSTING
    }

    public record Summary(
            long preparingCount, long inProgressCount, long deadlineWithin7DaysCount, int schedulesWithin7DaysCount) {}

    public record Recommendations(
            String conditionText, List<PostingSummaryResponse> items, UnavailableReason unavailableReason) {}

    public enum UnavailableReason {
        CAREER_PROFILE_REQUIRED,
        BASE_RESUME_REQUIRED,
        NO_RECOMMENDATIONS
    }

    public record Day(LocalDate date, boolean isToday, boolean isWeekend, List<DayItem> items, int moreCount) {

        private static final int MAX_ITEMS = 3;

        public static Day of(LocalDate date, boolean isToday, List<DayItem> items) {
            DayOfWeek day = date.getDayOfWeek();
            return new Day(
                    date,
                    isToday,
                    day == DayOfWeek.SATURDAY || day == DayOfWeek.SUNDAY,
                    items.stream().limit(MAX_ITEMS).toList(),
                    Math.max(items.size() - MAX_ITEMS, 0));
        }
    }

    public record DayItem(
            EventType type, @JsonFormat(pattern = "HH:mm") LocalTime startTime, String title, Long applicationId) {

        public static DayItem of(Event event, String title) {
            return new DayItem(event.type(), event.startTime(), title, event.applicationId());
        }
    }

    /** applied 는 마감 줄에만 있다. */
    public record UpcomingItem(
            EventType type,
            ScheduleKind scheduleKind,
            String title,
            LocalDate date,
            @JsonFormat(pattern = "HH:mm") LocalTime startTime,
            Long applicationId,
            Boolean applied) {

        public static UpcomingItem from(Event event) {
            return new UpcomingItem(
                    event.type(),
                    event.scheduleKind(),
                    event.title(),
                    event.date(),
                    event.startTime(),
                    event.applicationId(),
                    event.applicationStatus() == null
                            ? null
                            : event.applicationStatus() != ApplicationStatus.PREPARING);
        }
    }
}
