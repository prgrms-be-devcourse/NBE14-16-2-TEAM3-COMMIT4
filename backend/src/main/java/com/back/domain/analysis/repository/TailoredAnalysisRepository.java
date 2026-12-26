package com.back.domain.analysis.repository;

import com.back.domain.analysis.entity.AnalysisStatus;
import com.back.domain.analysis.entity.TailoredAnalysis;
import java.util.List;
import java.util.Optional;
import org.springframework.data.domain.Limit;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;

public interface TailoredAnalysisRepository extends JpaRepository<TailoredAnalysis, Long> {

    /** 내 분석을 최신 순으로. null 인 조건은 거르지 않는다. */
    @EntityGraph(attributePaths = "posting.company")
    @Query("""
            select a from TailoredAnalysis a
            where a.userId = :userId
              and (:postingId is null or a.posting.id = :postingId)
              and (:applicationPostingId is null or a.posting.id = :applicationPostingId)
              and (:cursor is null or a.id < :cursor)
            order by a.id desc
            """)
    List<TailoredAnalysis> findPage(Long userId, Long postingId, Long applicationPostingId, Long cursor, Limit limit);

    Optional<TailoredAnalysis> findByIdAndUserId(Long id, Long userId);

    Optional<TailoredAnalysis> findFirstByUserIdOrderByIdDesc(Long userId);

    Optional<TailoredAnalysis> findFirstByUserIdAndBundleKeyAndStatusOrderByIdDesc(
            Long userId, String bundleKey, AnalysisStatus status);

    List<TailoredAnalysis> findByApplicationIdOrderByIdDesc(Long applicationId);

    @Modifying
    @Query("""
            update TailoredAnalysis a set a.applicationId = :applicationId
            where a.userId = :userId and a.posting.id = :postingId and a.applicationId is null
            """)
    void linkApplication(Long userId, Long postingId, Long applicationId);
}
