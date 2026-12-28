import { apiFetch } from "@/lib/api/client";
import type { CursorPageResponse } from "@/lib/api/types";
import { requireSameUser } from "@/lib/auth/token";

import type { DocType as BaseDocType } from "../../analyses/_lib/types";
import type { ApplicationStatus, Reference } from "../../jobs/_lib/types";

export type { BaseDocType };
export type DocType = BaseDocType | "ETC";

/** `FAILED`는 마지막 AI 검토가 실패한 것이다. 앞서 저장한 결과는 남아 있을 수 있다. */
export type ReviewStatus = "PROCESSING" | "DONE" | "FAILED";

export type DocumentVersion = {
  id: number;
  versionNo: number;
  fileName: string;
  sizeBytes: number;
  uploadedAt: string;
  memo: string | null;
  isBase: boolean;
  extractFailed: boolean;
  attachedCount: number;
  /** 검토한 적이 없으면 null. 저장된 결과가 없으면 `id`만 null 이다. */
  review: { id: number | null; status: ReviewStatus } | null;
};

export type DocumentDetail = {
  id: number;
  docType: DocType;
  name: string;
  /** 최신 순 */
  versions: DocumentVersion[];
  attachedApplications: {
    applicationId: number;
    companyName: string;
    postingTitle: string;
    versionNo: number;
    status: ApplicationStatus;
  }[];
};

/** 문서 한 버전을 읽은 결과(명세 3-13). 저장된 결과가 없으면 `id`가 null 이고 목록은 비어 있다. */
export type DocumentReview = {
  id: number | null;
  documentVersionId: number;
  method: "AI" | "MANUAL" | null;
  status: ReviewStatus;
  jobCategories: { value: string }[];
  careerYears: number | null;
  education: string | null;
  regions: Reference[];
  skills: ReviewSkill[];
  talentTags: Reference[];
  experiences: { id: number; content: string }[];
};

/** `score`는 어학처럼 점수가 있는 것에만 있다. */
export type ReviewSkill = Reference & { score: number | null };

export type DiffLine = { type: "SAME" | "REMOVED" | "ADDED"; text: string };

export type DocumentSummary = {
  id: number;
  docType: DocType;
  name: string;
  isBase: boolean;
  latestVersion: {
    id: number;
    versionNo: number;
    fileName: string;
    sizeBytes: number;
    uploadedAt: string;
    /** 파일에서 글자를 뽑지 못했다. */
    extractFailed: boolean;
  };
  versionCount: number;
  attachedApplicationCount: number;
};

type DocumentPage = CursorPageResponse<DocumentSummary> & {
  /** 종류 탭과 검색의 영향을 받지 않는 전체 개수 */
  countsByType: Record<DocType | "ALL", number>;
};

export type Storage = { usedBytes: number; limitBytes: number };

export function fetchDocuments(
  docType: DocType | null,
  keyword: string,
  cursor: string,
  signal: AbortSignal,
) {
  const params = new URLSearchParams();
  if (docType) params.set("docType", docType);
  if (keyword) params.set("query", keyword);
  if (cursor) params.set("cursor", cursor);
  const search = params.toString();
  return apiFetch<DocumentPage>(search ? `/documents?${search}` : "/documents", { signal });
}

export function fetchStorage(signal: AbortSignal) {
  return apiFetch<Storage>("/documents/storage", { signal });
}

/** 종류마다 베이스로 정한 문서와 버전. 정하지 않은 종류는 null 이다. */
export function fetchBaseDocuments(signal: AbortSignal) {
  return apiFetch<Record<BaseDocType, { documentId: number; versionNo: number } | null>>(
    "/base-documents",
    { signal },
  );
}

/** `form` 의 칸 이름은 서버가 받는 이름(docType, name, file, memo)과 같다. */
export function uploadDocument(form: FormData) {
  return apiFetch<UploadedDocument>("/documents", { method: "POST", body: form });
}

type UploadedVersion = { id: number; versionNo: number; extractFailed: boolean };

type UploadedDocument = {
  documentId: number;
  version: UploadedVersion;
  /** 첫 문서라 AI 검토를 자동으로 시작했으면 PROCESSING. 시작하지 않았으면 null */
  reviewStatus: "PROCESSING" | null;
};

/** `form` 의 칸은 file, memo 다. */
export function uploadVersion(documentId: number, form: FormData) {
  return apiFetch<UploadedVersion>(`/documents/${documentId}/versions`, {
    method: "POST",
    body: form,
  });
}

/** 기다리는 사이에 로그아웃했거나 다른 사람이 로그인하면 결과가 무엇이든 `SESSION_CHANGED`로 끝낸다. */
export async function asUser<T>(userId: number, send: () => Promise<T>): Promise<T> {
  requireSameUser(userId);
  try {
    return await send();
  } finally {
    requireSameUser(userId);
  }
}

export function fetchDocument(id: string, signal: AbortSignal) {
  return apiFetch<DocumentDetail>(`/documents/${id}`, { signal });
}

/** 베이스 문서였으면 이제 베이스가 빈 종류를 준다. */
export function deleteDocument(id: number) {
  return apiFetch<{ clearedBaseType: BaseDocType | null }>(`/documents/${id}`, {
    method: "DELETE",
  });
}

export function deleteVersion(documentId: number, versionId: number) {
  return apiFetch<void>(`/documents/${documentId}/versions/${versionId}`, { method: "DELETE" });
}

/** 같은 줄까지 모두 받는다. '바뀐 곳만 보기'는 화면에서 거른다. */
export function compareVersions(documentId: number, from: number, to: number, signal: AbortSignal) {
  const query = new URLSearchParams({ from: String(from), to: String(to), mode: "FULL" });
  return apiFetch<{ lines: DiffLine[] }>(`/documents/${documentId}/compare?${query}`, { signal });
}

const json = (method: string, body: object) => ({ method, body: JSON.stringify(body) });

/** AI 검토를 시작하면 `PROCESSING`이다. 이미 AI 로 읽은 파일이면 그 결과가 있는 버전을 준다. */
export function startReview(versionId: number) {
  return apiFetch<{ documentVersionId: number; status: ReviewStatus }>(
    `/document-versions/${versionId}/reviews`,
    json("POST", { method: "AI" }),
  );
}

export function fetchReview(versionId: number, signal: AbortSignal) {
  return apiFetch<DocumentReview>(`/document-versions/${versionId}/review`, { signal });
}

export type Picked = { skills: { id: number; score: number | null }[]; talentTagIds: number[] };

/** AI 없이 직접 고른 것을 저장한다. 창에 없는 칸은 비워 둔다. */
export function writeReview(versionId: number, picked: Picked) {
  return apiFetch<DocumentReview>(
    `/document-versions/${versionId}/reviews`,
    json("POST", {
      method: "MANUAL",
      jobCategories: [],
      careerYears: null,
      education: null,
      regionIds: [],
      experiences: [],
      ...picked,
    }),
  );
}

/** 서버는 전체를 바꾸므로 창에 보이지 않는 칸은 받은 그대로 돌려보낸다. */
export function updateReview(review: DocumentReview, picked: Picked) {
  return apiFetch<DocumentReview>(
    `/document-reviews/${review.id}`,
    json("PUT", {
      jobCategories: review.jobCategories.map(({ value }) => value),
      careerYears: review.careerYears,
      education: review.education,
      regionIds: review.regions.map(({ id }) => id),
      experiences: review.experiences.map(({ id, content }) => ({ id, content })),
      ...picked,
    }),
  );
}

export function setBaseDocument(docType: BaseDocType, documentVersionId: number) {
  return apiFetch<unknown>(`/base-documents/${docType}`, json("PUT", { documentVersionId }));
}

export function fetchTalentTags(signal: AbortSignal) {
  return apiFetch<Reference[]>("/talent-tags", { signal });
}
