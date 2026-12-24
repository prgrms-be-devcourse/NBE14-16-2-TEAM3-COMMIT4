import { ApiError, apiFetch } from "../../../lib/api/client";
import type { PostingDetail, PostingList } from "./types";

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

/** 4xx 는 다시 불러도 같으므로 한 번만 부르고, 그 밖의 실패는 한 번 더 부른다. */
export function retryServerError(failureCount: number, error: Error) {
  const clientError = error instanceof ApiError && error.status >= 400 && error.status < 500;
  return !clientError && failureCount < 1;
}
