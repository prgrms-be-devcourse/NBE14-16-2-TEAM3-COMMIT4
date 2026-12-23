package com.back.domain.application.dto;

import com.back.domain.application.entity.Application;
import com.back.domain.application.entity.ApplicationStatus;
import com.back.domain.posting.entity.JobPosting;
import com.back.domain.posting.entity.PostingStatus;
import com.fasterxml.jackson.annotation.JsonProperty;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneId;

public record ApplicationSummaryResponse(
        Long id,
        ApplicationStatus status,
        Posting posting,
        Documents documents,
        boolean deadlineAlertOn,
        OffsetDateTime createdAt) {

    public static ApplicationSummaryResponse ofNew(Application application) {
        return new ApplicationSummaryResponse(
                application.getId(),
                application.getStatus(),
                Posting.from(application.getPosting()),
                new Documents(null, null, null),
                application.isDeadlineAlertOn(),
                application.getCreatedAt().atZone(ZoneId.systemDefault()).toOffsetDateTime());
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
            @JsonProperty("COVER_LETTER") AttachedDocument coverLetter) {}

    public record AttachedDocument(String documentName, String label) {}
}
