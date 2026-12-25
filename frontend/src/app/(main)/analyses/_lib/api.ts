import { apiFetch } from "@/lib/api/client";

import type { CursorPageResponse } from "@/lib/api/types";

import type { AiUsage, AnalysisCurrent, AnalysisResult, AnalysisSummary } from "./types";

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
