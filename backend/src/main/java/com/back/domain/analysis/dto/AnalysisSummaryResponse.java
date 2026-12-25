package com.back.domain.analysis.dto;

import com.back.domain.analysis.entity.AnalysisStatus;
import com.back.domain.analysis.entity.AnalysisVerdict;
import com.back.domain.analysis.entity.TailoredAnalysis;
import com.back.domain.analysis.entity.TailoredAnalysisDocument;
import java.math.BigDecimal;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.util.Comparator;
import java.util.List;

/** 지난 분석 목록의 한 줄 (API 명세 4-6). */
public record AnalysisSummaryResponse(
        Long id,
        Long postingId,
        String companyName,
        String postingTitle,
        AnalysisStatus status,
        BigDecimal requiredMatchRate,
        AnalysisVerdict verdict,
        List<String> documentLabels,
        OffsetDateTime createdAt) {

    public static AnalysisSummaryResponse of(TailoredAnalysis analysis, List<TailoredAnalysisDocument> documents) {
        return new AnalysisSummaryResponse(
                analysis.getId(),
                analysis.getPosting().getId(),
                analysis.getPosting().getCompany().getName(),
                analysis.getPosting().getTitle(),
                analysis.getStatus(),
                analysis.getRequiredMatchRate(),
                analysis.getVerdict(),
                documents.stream()
                        .sorted(Comparator.comparing(TailoredAnalysisDocument::getDocType))
                        .map(TailoredAnalysisDocument::getVersionLabel)
                        .toList(),
                analysis.getCreatedAt().atZone(ZoneId.systemDefault()).toOffsetDateTime());
    }
}
