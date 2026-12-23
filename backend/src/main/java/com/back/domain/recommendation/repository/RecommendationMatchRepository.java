package com.back.domain.recommendation.repository;

import com.back.domain.recommendation.entity.RecommendationMatch;
import com.back.domain.recommendation.entity.RecommendationMatchId;
import org.springframework.data.jpa.repository.JpaRepository;

public interface RecommendationMatchRepository extends JpaRepository<RecommendationMatch, RecommendationMatchId> {}
