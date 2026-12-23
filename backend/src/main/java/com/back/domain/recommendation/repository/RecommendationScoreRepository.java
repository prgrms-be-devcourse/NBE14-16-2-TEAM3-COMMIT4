package com.back.domain.recommendation.repository;

import com.back.domain.recommendation.entity.RecommendationScore;
import com.back.domain.recommendation.entity.RecommendationScoreId;
import org.springframework.data.jpa.repository.JpaRepository;

public interface RecommendationScoreRepository extends JpaRepository<RecommendationScore, RecommendationScoreId> {}
