package com.back.domain.posting.repository;

import com.back.domain.application.entity.ApplicationStatus;
import java.time.LocalDate;

public record PostingDeadline(
        Long postingId,
        String companyName,
        String title,
        LocalDate date,
        Long applicationId,
        ApplicationStatus applicationStatus,
        boolean recommended) {}
