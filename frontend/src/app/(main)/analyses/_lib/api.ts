import { apiFetch } from "@/lib/api/client";
import type { CursorPageResponse } from "@/lib/api/types";

import type {
  AiUsage,
  AnalysisCurrent,
  AnalysisOptions,
  AnalysisResult,
  AnalysisStart,
  AnalysisStarted,
  AnalysisSummary,
} from "./types";

export function fetchAnalysis(id: string, signal: AbortSignal) {
  return apiFetch<AnalysisResult>(`/analyses/${id}`, { signal });
}

export function fetchCurrentAnalysis(signal: AbortSignal) {
  return apiFetch<AnalysisCurrent>("/analyses/current", { signal });
}

export function fetchAnalyses(cursor: string, signal: AbortSignal) {
  const search = cursor ? `?${new URLSearchParams({ cursor })}` : "";
  return apiFetch<CursorPageResponse<AnalysisSummary>>(`/analyses${search}`, { signal });
}

/** 오늘 남은 AI 횟수 (API 명세 4-3). */
export function fetchAiUsage(signal: AbortSignal) {
  return apiFetch<{ ANALYSIS: AiUsage }>("/ai-usage", { signal });
}

/** 분석 창의 처음 값 (API 명세 4-2). */
export function fetchAnalysisOptions(
  postingId: number,
  applicationId: number | undefined,
  signal: AbortSignal,
) {
  const search = new URLSearchParams({ postingId: String(postingId) });
  if (applicationId !== undefined) search.set("applicationId", String(applicationId));
  return apiFetch<AnalysisOptions>(`/analyses/options?${search}`, { signal });
}

/** 맞춤 서류 분석 요청 (API 명세 4-5). */
export function startAnalysis(body: AnalysisStart) {
  return apiFetch<AnalysisStarted>("/analyses", {
    method: "POST",
    headers: { "Content-Type": "application/json" },
    body: JSON.stringify(body),
  });
}

/** 외부 AI 처리 동의 (API 명세 4-4). */
export function consentToAi() {
  return apiFetch<void>("/users/me/ai-consent", { method: "POST" });
}
