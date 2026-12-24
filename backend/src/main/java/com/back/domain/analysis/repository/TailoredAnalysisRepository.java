package com.back.domain.analysis.repository;

import com.back.domain.analysis.entity.TailoredAnalysis;
import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;

public interface TailoredAnalysisRepository extends JpaRepository<TailoredAnalysis, Long> {

    @EntityGraph(attributePaths = "posting.company")
    List<TailoredAnalysis> findByUserIdOrderByIdDesc(Long userId);

    Optional<TailoredAnalysis> findByIdAndUserId(Long id, Long userId);

    List<TailoredAnalysis> findByApplicationIdOrderByIdDesc(Long applicationId);

    @Modifying
    @Query("""
            update TailoredAnalysis a set a.applicationId = :applicationId
            where a.userId = :userId and a.posting.id = :postingId and a.applicationId is null
            """)
    void linkApplication(Long userId, Long postingId, Long applicationId);
}
