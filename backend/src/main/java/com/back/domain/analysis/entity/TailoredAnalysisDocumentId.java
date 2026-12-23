package com.back.domain.analysis.entity;

import com.back.domain.document.entity.DocType;

/** tailored_analysis_documents 의 기본 키: 분석 id 와 문서 종류. 이름은 엔티티의 칸 이름과 같아야 해서 Id 를 붙이지 않는다. */
public record TailoredAnalysisDocumentId(Long analysis, DocType docType) {}
