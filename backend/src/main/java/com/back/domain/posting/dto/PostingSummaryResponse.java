package com.back.domain.posting.dto;

import com.back.domain.application.entity.Application;
import com.back.domain.application.entity.ApplicationStatus;
import com.back.domain.posting.entity.Company;
import com.back.domain.posting.entity.JobPosting;
import com.back.domain.posting.entity.PostingStatus;
import com.back.domain.posting.entity.SourceType;
import com.back.domain.reference.dto.ReferenceResponse;
import com.back.domain.reference.entity.CompanySize;
import com.back.domain.reference.entity.JobCategory;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;

/** 공고 요약 (API 명세의 PostingSummary). 추천은 아직 계산하지 않아 recommendation 은 항상 null 이다. */
public record PostingSummaryResponse(
        Long id,
        CompanyResponse company,
        String title,
        JobCategory jobCategory,
        String experience,
        Integer minCareerYears,
        Integer maxCareerYears,
        ReferenceResponse region,
        List<ReferenceResponse> skills,
        LocalDate deadline,
        PostingStatus status,
        SourceType sourceType,
        boolean isNew,
        boolean sourceRemoved,
        MyApplication myApplication,
        Object recommendation) {

    private static final int NEW_DAYS = 3;

    public static PostingSummaryResponse of(
            JobPosting posting, List<ReferenceResponse> skills, MyApplication myApplication, LocalDateTime now) {
        return new PostingSummaryResponse(
                posting.getId(),
                CompanyResponse.from(posting.getCompany()),
                posting.getTitle(),
                posting.getJobCategory(),
                posting.getExperience(),
                posting.getMinCareerYears(),
                posting.getMaxCareerYears(),
                posting.getRegion() == null ? null : ReferenceResponse.from(posting.getRegion()),
                skills,
                posting.getDeadline(),
                posting.getStatus(),
                posting.getSourceType(),
                posting.getFirstCollectedAt().isAfter(now.minusDays(NEW_DAYS)),
                posting.getSourceRemovedAt() != null,
                myApplication,
                null);
    }

    public record MyApplication(Long id, ApplicationStatus status) {

        public static MyApplication from(Application application) {
            return new MyApplication(application.getId(), application.getStatus());
        }
    }

    public record CompanyResponse(Long id, String name, String logoUrl, CompanySize companySize) {

        static CompanyResponse from(Company company) {
            return new CompanyResponse(
                    company.getId(), company.getName(), company.getLogoUrl(), company.getCompanySize());
        }
    }
}
