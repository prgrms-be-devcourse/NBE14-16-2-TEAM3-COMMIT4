package com.back.domain.analysis.entity;

import com.back.domain.document.entity.DocType;
import com.back.domain.posting.entity.PostingRequirement;
import com.back.domain.posting.entity.RequirementKind;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.FetchType;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

/** 분석 결과에서 요건 하나를 본 내용. */
@Getter
@Entity
@Table(name = "tailored_analysis_items")
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class TailoredAnalysisItem {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "analysis_id", nullable = false)
    private TailoredAnalysis analysis;

    /** 공고 요건을 다시 정리하면 DB 가 null 로 바꾼다. 그때 원문은 postingQuote 에 남아 있다. */
    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "requirement_id")
    private PostingRequirement requirement;

    @Enumerated(EnumType.STRING)
    @JdbcTypeCode(SqlTypes.VARCHAR)
    @Column(name = "requirement_kind", nullable = false, length = 10)
    private RequirementKind requirementKind;

    @Enumerated(EnumType.STRING)
    @JdbcTypeCode(SqlTypes.VARCHAR)
    @Column(name = "result", nullable = false, length = 20)
    private AnalysisItemResult result;

    @JdbcTypeCode(SqlTypes.LONGVARCHAR)
    @Column(name = "posting_quote", columnDefinition = "TEXT")
    private String postingQuote;

    @JdbcTypeCode(SqlTypes.LONGVARCHAR)
    @Column(name = "document_quote", columnDefinition = "TEXT")
    private String documentQuote;

    @Enumerated(EnumType.STRING)
    @JdbcTypeCode(SqlTypes.VARCHAR)
    @Column(name = "evidence_doc_type", length = 15)
    private DocType evidenceDocType;

    @JdbcTypeCode(SqlTypes.LONGVARCHAR)
    @Column(name = "suggestion", columnDefinition = "TEXT")
    private String suggestion;

    @Enumerated(EnumType.STRING)
    @JdbcTypeCode(SqlTypes.VARCHAR)
    @Column(name = "suggest_doc_type", length = 15)
    private DocType suggestDocType;

    public TailoredAnalysisItem(
            TailoredAnalysis analysis,
            PostingRequirement requirement,
            AnalysisItemResult result,
            String postingQuote,
            String documentQuote,
            DocType evidenceDocType,
            String suggestion,
            DocType suggestDocType) {
        if (!requirement.belongsTo(analysis.getPosting())) {
            throw new IllegalArgumentException("같은 공고의 요건만 분석 결과에 이을 수 있습니다.");
        }
        // 분석에는 ETC 문서를 보내지 않는다. 이 두 칸은 DB 에 CHECK 가 없어 여기서 막는다.
        if (evidenceDocType == DocType.ETC || suggestDocType == DocType.ETC) {
            throw new IllegalArgumentException("분석 결과의 문서 종류는 ETC 일 수 없습니다.");
        }
        this.analysis = analysis;
        this.requirement = requirement;
        this.requirementKind = requirement.getKind();
        this.result = result;
        this.postingQuote = postingQuote;
        this.documentQuote = documentQuote;
        this.evidenceDocType = evidenceDocType;
        this.suggestion = suggestion;
        this.suggestDocType = suggestDocType;
    }
}
