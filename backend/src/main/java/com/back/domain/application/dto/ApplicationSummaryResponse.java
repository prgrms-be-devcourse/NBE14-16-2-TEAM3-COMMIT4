package com.back.domain.application.dto;

import com.back.domain.application.entity.Application;
import com.back.domain.application.entity.ApplicationStatus;
import com.back.domain.posting.entity.JobPosting;
import com.back.domain.posting.entity.PostingStatus;
import com.fasterxml.jackson.annotation.JsonProperty;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneId;

/** 지원 하나의 요약. */
public record ApplicationSummaryResponse(
        Long id,
        ApplicationStatus status,
        Posting posting,
        Documents documents,
        boolean deadlineAlertOn,
        OffsetDateTime createdAt) {

    /** 방금 만든 지원의 응답. 아직 붙인 문서가 없다. 공고와 회사는 미리 읽어 둬야 한다. */
    public static ApplicationSummaryResponse from(Application application) {
        return new ApplicationSummaryResponse(
                application.getId(),
                application.getStatus(),
                Posting.from(application.getPosting()),
                new Documents(null, null, null),
                application.isDeadlineAlertOn(),
                // 서버의 기본 시간대는 한국 시간이다 (BackendApplication)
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

    /** 종류마다 한 칸. 비어 있어도 세 칸 모두 null 로 나간다. */
    public record Documents(
            @JsonProperty("RESUME") AttachedDocument resume,
            @JsonProperty("PORTFOLIO") AttachedDocument portfolio,
            @JsonProperty("COVER_LETTER") AttachedDocument coverLetter) {}

    public record AttachedDocument(String documentName, String label) {}
}
