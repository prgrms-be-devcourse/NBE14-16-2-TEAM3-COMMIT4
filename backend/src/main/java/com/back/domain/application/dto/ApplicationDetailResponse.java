package com.back.domain.application.dto;

import com.back.domain.application.entity.Application;
import com.back.domain.application.entity.ApplicationStatus;
import com.back.domain.application.entity.ApplicationStatusHistory;
import com.back.domain.application.repository.SubmittedDocumentRow;
import com.back.domain.document.entity.DocType;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.util.Comparator;
import java.util.List;

public record ApplicationDetailResponse(
        Long id,
        ApplicationStatus status,
        boolean documentsLocked,
        boolean deadlineAlertOn,
        List<TimelineEntry> timeline) {

    public static ApplicationDetailResponse of(
            Application application,
            List<ApplicationStatusHistory> histories,
            List<SubmittedDocumentRow> submittedDocuments) {
        return new ApplicationDetailResponse(
                application.getId(),
                application.getStatus(),
                application.isDocumentsLocked(),
                application.isDeadlineAlertOn(),
                histories.stream()
                        .map(history -> TimelineEntry.of(history, history == histories.getLast(), submittedDocuments))
                        .toList());
    }

    public record TimelineEntry(
            Long historyId,
            ApplicationStatus status,
            OffsetDateTime changedAt,
            boolean isCurrent,
            List<SubmittedDocument> submittedDocuments) {

        private static TimelineEntry of(
                ApplicationStatusHistory history, boolean isCurrent, List<SubmittedDocumentRow> submittedDocuments) {
            return new TimelineEntry(
                    history.getId(),
                    history.getStatus(),
                    history.getChangedAt().atZone(ZoneId.systemDefault()).toOffsetDateTime(),
                    isCurrent,
                    submittedDocuments.stream()
                            .filter(row -> row.historyId().equals(history.getId()))
                            .sorted(Comparator.comparing(SubmittedDocumentRow::docType))
                            .map(row -> new SubmittedDocument(row.docType(), row.label(), row.fileName()))
                            .toList());
        }
    }

    public record SubmittedDocument(DocType docType, String label, String fileName) {}
}
