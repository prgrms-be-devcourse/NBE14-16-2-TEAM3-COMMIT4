import { apiFetch } from "@/lib/api/client";
import { QUICK_TIMEOUT_MS } from "@/lib/api/request";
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
  // 답이 없으면 기다리는 화면이 멈춘 줄 모르므로 시간을 정한다.
  return apiFetch<AnalysisCurrent>("/analyses/current", { signal, timeoutMs: QUICK_TIMEOUT_MS });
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
export function fetchAnalysisOptions(postingId: number, signal: AbortSignal) {
  return apiFetch<AnalysisOptions>(`/analyses/options?postingId=${postingId}`, { signal });
}

/** 이 공고의 가장 최근 분석 id. 없으면 0 */
export async function fetchLatestAnalysisId(postingId: number, signal: AbortSignal) {
  const page = await apiFetch<CursorPageResponse<AnalysisSummary>>(
    `/analyses?postingId=${postingId}&size=1`,
    // 답이 없으면 끝난 분석을 가리지 못해 창이 멈추므로 시간을 정한다.
    { signal, timeoutMs: QUICK_TIMEOUT_MS },
  );
  return page.items[0]?.id ?? 0;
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
