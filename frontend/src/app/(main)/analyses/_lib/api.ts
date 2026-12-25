import { apiFetch } from "@/lib/api/client";

import type { AnalysisResult } from "./types";

export function fetchAnalysis(id: string, signal: AbortSignal) {
  return apiFetch<AnalysisResult>(`/analyses/${id}`, { signal });
}
