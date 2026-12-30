import type { PostingSummary } from "../_lib/types";

export const FIT_NAMES = { HIGH: "높음", MEDIUM: "보통", LOW: "낮음" };

/** 추천 표시의 글. 추천이 아니거나 점수가 없으면 null 이다. 글은 여기에서만 정한다. */
export function recommendationLabel(recommendation: PostingSummary["recommendation"]) {
  return recommendation?.isRecommended
    ? `추천 · 맞는 정도 ${FIT_NAMES[recommendation.fitLevel]}`
    : null;
}
