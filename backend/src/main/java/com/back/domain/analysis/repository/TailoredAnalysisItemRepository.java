package com.back.domain.analysis.repository;

import com.back.domain.analysis.entity.TailoredAnalysisItem;
import java.util.List;
import org.springframework.data.jpa.repository.JpaRepository;

public interface TailoredAnalysisItemRepository extends JpaRepository<TailoredAnalysisItem, Long> {

    List<TailoredAnalysisItem> findByAnalysisIdOrderById(Long analysisId);
}
