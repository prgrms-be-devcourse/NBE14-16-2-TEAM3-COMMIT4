package com.back.domain.analysis.repository;

import com.back.domain.analysis.entity.TailoredAnalysisDocument;
import com.back.domain.analysis.entity.TailoredAnalysisDocumentId;
import java.util.List;
import org.springframework.data.jpa.repository.JpaRepository;

public interface TailoredAnalysisDocumentRepository
        extends JpaRepository<TailoredAnalysisDocument, TailoredAnalysisDocumentId> {

    List<TailoredAnalysisDocument> findByAnalysisId(Long analysisId);

    List<TailoredAnalysisDocument> findByAnalysisIdIn(List<Long> analysisIds);
}
