import { ApiError, apiFetch } from "@/lib/api/client";
import { QUICK_TIMEOUT_MS, SLOW_TIMEOUT_MS } from "@/lib/api/request";

import type {
  ApplicationStatus,
  FitSummary,
  PostingDetail,
  PostingImport,
  PostingImportPreview,
  PostingImportRequest,
  PostingList,
  Reference,
} from "./types";

export function fetchPostings(query: URLSearchParams, cursor: string, signal: AbortSignal) {
  const params = new URLSearchParams(query);
  if (cursor) {
    params.set("cursor", cursor);
  }
  const search = params.toString();
  return apiFetch<PostingList>(search ? `/postings?${search}` : "/postings", { signal });
}

export function fetchPosting(id: string, signal: AbortSignal) {
  return apiFetch<PostingDetail>(`/postings/${id}`, { signal });
}

/** 점수를 계산하는 중이면 202 와 함께 `status` 만 온다. */
export function fetchFitSummary(postingId: number, signal: AbortSignal) {
  return apiFetch<FitSummary | { status: "CALCULATING" }>(`/postings/${postingId}/fit-summary`, {
    signal,
  });
}

/** 4xx 는 다시 불러도 같으므로 한 번만 부르고, 그 밖의 실패는 한 번 더 부른다. */
export function retryServerError(failureCount: number, error: Error) {
  const clientError = error instanceof ApiError && error.status >= 400 && error.status < 500;
  return !clientError && failureCount < 1;
}

export function fetchRegions(signal: AbortSignal) {
  return apiFetch<Reference[]>("/regions", { signal });
}

/** 검색어가 없으면 전부 준다. 서버는 스킬의 다른 이름으로도 찾는다. */
export function fetchSkills(keyword: string, signal: AbortSignal) {
  const search = keyword ? `?${new URLSearchParams({ query: keyword })}` : "";
  return apiFetch<Reference[]>(`/skills${search}`, { signal });
}

// 서버는 다른 사이트를 20초까지 읽는다.
export function previewPosting(url: string, signal: AbortSignal) {
  return apiFetch<PostingImportPreview>("/postings/import/preview", {
    method: "POST",
    body: JSON.stringify({ url }),
    signal,
    timeoutMs: SLOW_TIMEOUT_MS,
  });
}

export function addPosting(request: PostingImportRequest) {
  return apiFetch<PostingImport>("/postings/import", {
    method: "POST",
    body: JSON.stringify(request),
    timeoutMs: SLOW_TIMEOUT_MS,
  });
}

/** 담으면 '준비 중'인 지원이 생긴다. */
export function savePosting(postingId: number) {
  return apiFetch<{ id: number; status: ApplicationStatus }>("/applications", {
    method: "POST",
    body: JSON.stringify({ postingId }),
    timeoutMs: QUICK_TIMEOUT_MS,
  });
}
