package com.back.domain.application.dto;

import com.back.domain.application.entity.Application;
import com.back.domain.application.entity.ApplicationStatus;
import com.back.domain.application.entity.ApplicationStatusHistory;
import com.back.domain.application.repository.SubmittedDocumentRow;
import com.back.domain.document.entity.DocType;
import com.back.domain.posting.dto.PostingSummaryResponse;
import com.fasterxml.jackson.annotation.JsonProperty;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.util.Comparator;
import java.util.List;
import java.util.Map;

public record ApplicationDetailResponse(
        Long id,
        ApplicationStatus status,
        boolean documentsLocked,
        boolean deadlineAlertOn,
        PostingSummaryResponse posting,
        List<TimelineEntry> timeline,
        Documents documents) {

    public static ApplicationDetailResponse of(
            Application application,
            List<ApplicationStatusHistory> histories,
            List<SubmittedDocumentRow> submittedDocuments,
            PostingSummaryResponse posting,
            Map<DocType, ApplicationDocumentResponse> documents) {
        return new ApplicationDetailResponse(
                application.getId(),
                application.getStatus(),
                application.isDocumentsLocked(),
                application.isDeadlineAlertOn(),
                posting,
                histories.stream()
                        .map(history -> TimelineEntry.of(history, history == histories.getLast(), submittedDocuments))
                        .toList(),
                Documents.from(documents));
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

    public record Documents(
            @JsonProperty("RESUME") ApplicationDocumentResponse resume,
            @JsonProperty("PORTFOLIO") ApplicationDocumentResponse portfolio,
            @JsonProperty("COVER_LETTER") ApplicationDocumentResponse coverLetter) {

        private static Documents from(Map<DocType, ApplicationDocumentResponse> byType) {
            return new Documents(
                    byType.get(DocType.RESUME), byType.get(DocType.PORTFOLIO), byType.get(DocType.COVER_LETTER));
        }
    }
}
