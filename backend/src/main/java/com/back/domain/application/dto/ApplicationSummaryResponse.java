package com.back.domain.application.dto;

import com.back.domain.application.entity.Application;
import com.back.domain.application.entity.ApplicationStatus;
import com.back.domain.application.repository.AttachedDocumentRow;
import com.back.domain.document.entity.DocType;
import com.back.domain.posting.entity.JobPosting;
import com.back.domain.posting.entity.PostingStatus;
import com.fasterxml.jackson.annotation.JsonProperty;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

public record ApplicationSummaryResponse(
        Long id,
        ApplicationStatus status,
        Posting posting,
        Documents documents,
        boolean deadlineAlertOn,
        OffsetDateTime createdAt) {

    public static ApplicationSummaryResponse of(Application application, List<AttachedDocumentRow> documents) {
        return new ApplicationSummaryResponse(
                application.getId(),
                application.getStatus(),
                Posting.from(application.getPosting()),
                Documents.from(documents),
                application.isDeadlineAlertOn(),
                application.getCreatedAt().atZone(ZoneId.systemDefault()).toOffsetDateTime());
    }

    public static List<ApplicationSummaryResponse> listOf(
            List<Application> applications, List<AttachedDocumentRow> documents) {
        Map<Long, List<AttachedDocumentRow>> byApplication =
                documents.stream().collect(Collectors.groupingBy(AttachedDocumentRow::applicationId));
        return applications.stream()
                .map(application -> of(application, byApplication.getOrDefault(application.getId(), List.of())))
                .toList();
    }

    public record Posting(
            Long id, String companyName, String logoUrl, String title, LocalDate deadline, PostingStatus status) {

        static Posting from(JobPosting posting) {
            return new Posting(
                    posting.getId(),
                    posting.getCompany().getName(),
                    posting.getCompany().getLogoUrl(),
                    posting.getTitle(),
                    posting.getDeadline(),
                    posting.getStatus());
        }
    }

    public record Documents(
            @JsonProperty("RESUME") AttachedDocument resume,
            @JsonProperty("PORTFOLIO") AttachedDocument portfolio,
            @JsonProperty("COVER_LETTER") AttachedDocument coverLetter) {

        static Documents from(List<AttachedDocumentRow> rows) {
            Map<DocType, AttachedDocument> byType =
                    rows.stream().collect(Collectors.toMap(AttachedDocumentRow::docType, AttachedDocument::from));
            return new Documents(
                    byType.get(DocType.RESUME), byType.get(DocType.PORTFOLIO), byType.get(DocType.COVER_LETTER));
        }
    }

    public record AttachedDocument(String documentName, String label) {

        static AttachedDocument from(AttachedDocumentRow row) {
            String label = "v" + row.sourceVersionNo() + "에서 시작";
            if (row.hasRevisionInPosting()) {
                label += ", 공고 안 v" + row.lastVersionNo();
            }
            return new AttachedDocument(row.documentName(), label);
        }
    }
}
