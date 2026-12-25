import { apiFetch } from "@/lib/api/client";

import type { AnalysisCurrent, AnalysisResult } from "./types";

export function fetchAnalysis(id: string, signal: AbortSignal) {
  return apiFetch<AnalysisResult>(`/analyses/${id}`, { signal });
}

export function fetchCurrentAnalysis(signal: AbortSignal) {
  return apiFetch<AnalysisCurrent>("/analyses/current", { signal });
}
