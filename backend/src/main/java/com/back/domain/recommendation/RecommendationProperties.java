package com.back.domain.recommendation;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * 추천 점수 설정.
 *
 * @param requiredWeight 필수 요건 배점
 * @param preferredWeight 우대사항 배점
 * @param talentWeight 인재상 배점
 * @param recommendScore 이 점수 이상이면 추천
 * @param minRequiredCount 비교할 필수 요건이 이 개수보다 적으면 점수를 주지 않는다
 */
@ConfigurationProperties("app.recommendation")
public record RecommendationProperties(
        @DefaultValue("60") int requiredWeight,
        @DefaultValue("25") int preferredWeight,
        @DefaultValue("15") int talentWeight,
        @DefaultValue("60") int recommendScore,
        @DefaultValue("2") int minRequiredCount) {}
