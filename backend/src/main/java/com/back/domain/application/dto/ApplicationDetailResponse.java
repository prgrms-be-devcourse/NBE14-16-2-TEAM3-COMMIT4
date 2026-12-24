package com.back.domain.application.dto;

import com.back.domain.application.entity.Application;
import com.back.domain.application.entity.ApplicationStatus;
import com.back.domain.application.entity.ApplicationStatusHistory;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.util.List;

public record ApplicationDetailResponse(
        Long id,
        ApplicationStatus status,
        boolean documentsLocked,
        boolean deadlineAlertOn,
        List<TimelineEntry> timeline) {

    public static ApplicationDetailResponse of(Application application, List<ApplicationStatusHistory> histories) {
        return new ApplicationDetailResponse(
                application.getId(),
                application.getStatus(),
                application.isDocumentsLocked(),
                application.isDeadlineAlertOn(),
                histories.stream()
                        .map(history -> TimelineEntry.of(history, history == histories.getLast()))
                        .toList());
    }

    public record TimelineEntry(Long historyId, ApplicationStatus status, OffsetDateTime changedAt, boolean isCurrent) {

        private static TimelineEntry of(ApplicationStatusHistory history, boolean isCurrent) {
            return new TimelineEntry(
                    history.getId(),
                    history.getStatus(),
                    history.getChangedAt().atZone(ZoneId.systemDefault()).toOffsetDateTime(),
                    isCurrent);
        }
    }
}
