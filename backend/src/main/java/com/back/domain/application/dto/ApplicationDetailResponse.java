package com.back.domain.application.dto;

import com.back.domain.analysis.entity.AnalysisVerdict;
import com.back.domain.analysis.entity.TailoredAnalysis;
import com.back.domain.application.entity.Application;
import com.back.domain.application.entity.ApplicationStatus;
import com.back.domain.application.entity.ApplicationStatusHistory;
import com.back.domain.application.repository.SubmittedDocumentRow;
import com.back.domain.document.entity.DocType;
import com.back.domain.posting.dto.PostingSummaryResponse;
import com.back.domain.schedule.entity.Schedule;
import com.back.domain.schedule.entity.ScheduleKind;
import com.fasterxml.jackson.annotation.JsonFormat;
import com.fasterxml.jackson.annotation.JsonProperty;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalTime;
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
        Documents documents,
        List<Analysis> analyses) {

    public static ApplicationDetailResponse of(
            Application application,
            List<ApplicationStatusHistory> histories,
            List<SubmittedDocumentRow> submittedDocuments,
            List<Schedule> schedules,
            PostingSummaryResponse posting,
            Map<DocType, ApplicationDocumentResponse> documents,
            List<TailoredAnalysis> analyses) {
        return new ApplicationDetailResponse(
                application.getId(),
                application.getStatus(),
                application.isDocumentsLocked(),
                application.isDeadlineAlertOn(),
                posting,
                histories.stream()
                        .map(history -> TimelineEntry.of(
                                history, history == histories.getLast(), submittedDocuments, schedules))
                        .toList(),
                Documents.from(documents),
                analyses.stream().map(Analysis::from).toList());
    }

    public record TimelineEntry(
            Long historyId,
            ApplicationStatus status,
            OffsetDateTime changedAt,
            boolean isCurrent,
            List<SubmittedDocument> submittedDocuments,
            List<ScheduleSummary> schedules) {

        private static TimelineEntry of(
                ApplicationStatusHistory history,
                boolean isCurrent,
                List<SubmittedDocumentRow> submittedDocuments,
                List<Schedule> schedules) {
            return new TimelineEntry(
                    history.getId(),
                    history.getStatus(),
                    history.getChangedAt().atZone(ZoneId.systemDefault()).toOffsetDateTime(),
                    isCurrent,
                    submittedDocuments.stream()
                            .filter(row -> row.historyId().equals(history.getId()))
                            .sorted(Comparator.comparing(SubmittedDocumentRow::docType))
                            .map(row -> new SubmittedDocument(row.docType(), row.label(), row.fileName()))
                            .toList(),
                    schedules.stream()
                            .filter(schedule ->
                                    schedule.getStatusHistory().getId().equals(history.getId()))
                            .map(ScheduleSummary::from)
                            .toList());
        }
    }

    public record SubmittedDocument(DocType docType, String label, String fileName) {}

    public record ScheduleSummary(
            Long id,
            ScheduleKind kind,
            String title,
            LocalDate date,
            @JsonFormat(pattern = "HH:mm") LocalTime startTime,
            @JsonFormat(pattern = "HH:mm") LocalTime endTime) {

        private static ScheduleSummary from(Schedule schedule) {
            return new ScheduleSummary(
                    schedule.getId(),
                    schedule.getKind(),
                    schedule.getTitle(),
                    schedule.getDate(),
                    schedule.getStartTime(),
                    schedule.getEndTime());
        }
    }

    public record Documents(
            @JsonProperty("RESUME") ApplicationDocumentResponse resume,
            @JsonProperty("PORTFOLIO") ApplicationDocumentResponse portfolio,
            @JsonProperty("COVER_LETTER") ApplicationDocumentResponse coverLetter) {

        private static Documents from(Map<DocType, ApplicationDocumentResponse> byType) {
            return new Documents(
                    byType.get(DocType.RESUME), byType.get(DocType.PORTFOLIO), byType.get(DocType.COVER_LETTER));
        }
    }

    public record Analysis(Long id, BigDecimal requiredMatchRate, AnalysisVerdict verdict, OffsetDateTime createdAt) {

        private static Analysis from(TailoredAnalysis analysis) {
            return new Analysis(
                    analysis.getId(),
                    analysis.getRequiredMatchRate(),
                    analysis.getVerdict(),
                    analysis.getCreatedAt().atZone(ZoneId.systemDefault()).toOffsetDateTime());
        }
    }
}
