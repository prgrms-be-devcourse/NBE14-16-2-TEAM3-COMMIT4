package com.back.domain.analysis.dto;

import com.back.domain.analysis.entity.AnalysisItemResult;
import com.back.domain.analysis.entity.AnalysisStatus;
import com.back.domain.analysis.entity.AnalysisVerdict;
import com.back.domain.analysis.entity.TailoredAnalysis;
import com.back.domain.analysis.entity.TailoredAnalysisDocument;
import com.back.domain.analysis.entity.TailoredAnalysisItem;
import com.back.domain.document.entity.DocType;
import com.back.domain.posting.entity.RequirementKind;
import java.math.BigDecimal;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.util.Comparator;
import java.util.List;

/** 분석 결과 하나 (API 명세 4-7). */
public record AnalysisResultResponse(
        Long id,
        Long postingId,
        Long applicationId,
        AnalysisStatus status,
        String unavailableReason,
        BigDecimal requiredMatchRate,
        AnalysisVerdict verdict,
        List<Item> items,
        List<Document> documents,
        OffsetDateTime createdAt) {

    public static AnalysisResultResponse of(
            TailoredAnalysis analysis, List<TailoredAnalysisItem> items, List<TailoredAnalysisDocument> documents) {
        return new AnalysisResultResponse(
                analysis.getId(),
                analysis.getPosting().getId(),
                analysis.getApplicationId(),
                analysis.getStatus(),
                analysis.getUnavailableReason(),
                analysis.getRequiredMatchRate(),
                analysis.getVerdict(),
                // DB 의 kind 는 글자라 그대로 정렬하면 우대사항이 먼저 온다. enum 에 적은 순서로 다시 놓는다.
                items.stream()
                        .sorted(Comparator.comparing(TailoredAnalysisItem::getRequirementKind))
                        .map(Item::from)
                        .toList(),
                documents.stream()
                        .sorted(Comparator.comparing(TailoredAnalysisDocument::getDocType))
                        .map(Document::from)
                        .toList(),
                analysis.getCreatedAt().atZone(ZoneId.systemDefault()).toOffsetDateTime());
    }

    public record Item(
            Long requirementId,
            RequirementKind kind,
            AnalysisItemResult result,
            String postingQuote,
            Evidence evidence,
            Suggestion suggestion) {

        private static Item from(TailoredAnalysisItem item) {
            return new Item(
                    // 공고 요건을 다시 정리하면 DB 가 연결을 지운다.
                    item.getRequirement() == null ? null : item.getRequirement().getId(),
                    item.getRequirementKind(),
                    item.getResult(),
                    item.getPostingQuote(),
                    item.getDocumentQuote() == null && item.getEvidenceDocType() == null
                            ? null
                            : new Evidence(item.getEvidenceDocType(), item.getDocumentQuote()),
                    item.getSuggestion() == null
                            ? null
                            : new Suggestion(item.getSuggestDocType(), item.getSuggestion()));
        }
    }

    public record Evidence(DocType docType, String quote) {}

    public record Suggestion(DocType docType, String text) {}

    /**
     * 분석할 때 읽은 문서.
     *
     * @param fileAvailable 파일이 남아 있는지. 버전을 지워도 다른 곳에서 쓰는 파일은 남는다.
     */
    public record Document(DocType docType, String label, boolean fileAvailable) {

        private static Document from(TailoredAnalysisDocument document) {
            return new Document(document.getDocType(), document.getVersionLabel(), document.getStoredFileId() != null);
        }
    }
}
