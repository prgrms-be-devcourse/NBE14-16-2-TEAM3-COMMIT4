package com.back.domain.analysis.repository;

import com.back.domain.analysis.entity.TailoredAnalysisDocument;
import com.back.domain.analysis.entity.TailoredAnalysisDocumentId;
import org.springframework.data.jpa.repository.JpaRepository;

public interface TailoredAnalysisDocumentRepository
        extends JpaRepository<TailoredAnalysisDocument, TailoredAnalysisDocumentId> {}
