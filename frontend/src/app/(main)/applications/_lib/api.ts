// 지원 API(API 명세 5장).
import { apiFetch } from "@/lib/api/client";
import { QUICK_TIMEOUT_MS } from "@/lib/api/request";
import type { CursorPageResponse } from "@/lib/api/types";

import { DOC_TYPE_NAMES } from "../../analyses/_lib/format";
import type { AnalysisVerdict, DocType } from "../../analyses/_lib/types";
import { APPLICATION_STATUSES } from "../../jobs/_lib/format";
import type { ApplicationStatus, PostingStatus, PostingSummary } from "../../jobs/_lib/types";

export type ApplicationSummary = {
  id: number;
  status: ApplicationStatus;
  posting: {
    id: number;
    companyName: string;
    logoUrl: string | null;
    title: string;
    /** `YYYY-MM-DD`. 상시 채용은 null */
    deadline: string | null;
    status: PostingStatus | null;
  };
  documents: Record<DocType, { documentName: string; label: string } | null>;
  deadlineAlertOn: boolean;
  createdAt: string;
};

export type ApplicationList = CursorPageResponse<ApplicationSummary> & {
  /** 상태 필터의 영향을 받지 않는 상태별 지원 수 */
  countsByStatus: Record<ApplicationStatus, number>;
  totalCount: number;
};

export type ApplicationBoard = Record<ApplicationStatus, ApplicationSummary[]>;

export type Schedule = {
  id: number;
  kind: "CODING_TEST" | "INTERVIEW" | "ETC";
  title: string;
  /** `YYYY-MM-DD` */
  date: string;
  /** `HH:mm`. 정하지 않았으면 null */
  startTime: string | null;
  endTime: string | null;
  /** 다른 회사 지원의 것까지, 내 다른 일정과 시간이 겹치면 true */
  hasOverlap: boolean;
};

/** 화면에서 보내는 일정. 제목과 시간을 비우면 null 이고, 빈 제목은 서버가 채운다. */
export type ScheduleInput = Pick<Schedule, "kind" | "date" | "startTime" | "endTime"> & {
  title: string | null;
};

export type SavedSchedule = {
  schedule: Omit<Schedule, "hasOverlap">;
  /** 시간이 겹치는 다른 일정 */
  overlaps: Pick<Schedule, "id" | "title" | "startTime" | "endTime">[];
};

export type TimelineStep = {
  historyId: number;
  status: ApplicationStatus;
  changedAt: string;
  /** 현재 상태인 줄이면 true */
  isCurrent?: boolean;
  /** 준비 중에서 다른 상태로 바꿀 때 붙어 있던 문서 */
  submittedDocuments: { docType: DocType; label: string; fileName: string }[];
  schedules: Schedule[];
};

export type AttachedDocument = {
  documentId: number;
  documentName: string;
  /** 내 문서에서 고른 버전. 이 공고의 v1 이다. */
  sourceVersion: { id: number; versionNo: number };
  /** 이 공고에서 올린 버전. 최신 순이고 v2 부터 있다. */
  versions: { id: number; versionNo: number; fileName: string; uploadedAt: string }[];
};

export type ApplicationDetail = {
  id: number;
  status: ApplicationStatus;
  /** 준비 중이 아니면 true. 문서를 고칠 수 없다. */
  documentsLocked: boolean;
  deadlineAlertOn: boolean;
  posting: PostingSummary;
  /** 시간 순 */
  timeline: TimelineStep[];
  documents: Record<DocType, AttachedDocument | null>;
  /** 분석하지 못했으면 일치율과 판정이 null 이다. */
  analyses: {
    id: number;
    requiredMatchRate: number | null;
    verdict: AnalysisVerdict | null;
    createdAt: string;
  }[];
};

/** 상태를 늘어놓는 순서 */
export const STATUS_ORDER = Object.keys(APPLICATION_STATUSES) as ApplicationStatus[];

export const DOC_TYPES = Object.keys(DOC_TYPE_NAMES) as DocType[];

export function fetchBoard(signal: AbortSignal) {
  return apiFetch<ApplicationBoard>("/applications/board", { signal });
}

export function fetchApplications(
  status: ApplicationStatus | null,
  cursor: string,
  signal: AbortSignal,
) {
  const params = new URLSearchParams();
  if (status) params.set("status", status);
  if (cursor) params.set("cursor", cursor);
  const search = params.toString();
  return apiFetch<ApplicationList>(search ? `/applications?${search}` : "/applications", {
    signal,
  });
}

export function fetchApplication(id: string, signal: AbortSignal) {
  return apiFetch<ApplicationDetail>(`/applications/${id}`, { signal });
}

export function changeStatus(id: number, status: ApplicationStatus, confirmNoDocuments: boolean) {
  return apiFetch<ApplicationDetail>(`/applications/${id}/status`, {
    method: "PATCH",
    body: JSON.stringify({ status, confirmNoDocuments }),
    timeoutMs: QUICK_TIMEOUT_MS,
  });
}

/** 내 문서 하나의 이름과 버전들. 버전은 최신 순이다. */
export function fetchDocumentVersions(documentId: number, signal?: AbortSignal) {
  return apiFetch<{
    name: string;
    versions: { id: number; versionNo: number; fileName: string; uploadedAt: string }[];
  }>(`/documents/${documentId}`, { signal });
}

/** 이 공고에서 올린 버전의 파일 */
export function fetchApplicationVersionFile(versionId: number) {
  return apiFetch<Blob>(`/application-document-versions/${versionId}/file`, { as: "blob" });
}

/** 내 문서에 있는 버전의 파일 */
export function fetchDocumentVersionFile(versionId: number) {
  return apiFetch<Blob>(`/document-versions/${versionId}/file`, { as: "blob" });
}

/** 지원을 지우면 함께 지워지는 것의 개수 */
export type DeletePreview = {
  attachedDocumentCount: number;
  applicationVersionCount: number;
  scheduleCount: number;
  historyCount: number;
  analysisCount: number;
  /** 이 지원에서만 쓰는 파일 */
  exclusiveFileCount: number;
};

export function fetchDeletePreview(id: number) {
  return apiFetch<DeletePreview>(`/applications/${id}/delete-preview`, {
    timeoutMs: QUICK_TIMEOUT_MS,
  });
}

export function deleteApplication(id: number) {
  return apiFetch<void>(`/applications/${id}`, { method: "DELETE", timeoutMs: QUICK_TIMEOUT_MS });
}

const documentPath = (applicationId: number, docType: DocType) =>
  `/applications/${applicationId}/documents/${docType}`;

/** 내 문서의 버전을 붙인다. 다른 것이 붙어 있으면 그 칸에서 올린 버전을 지우고 바꾼다. */
export function attachVersion(applicationId: number, docType: DocType, documentVersionId: number) {
  return apiFetch<AttachedDocument>(documentPath(applicationId, docType), {
    method: "PUT",
    body: JSON.stringify({ documentVersionId }),
  });
}

/** 내 문서에 새 문서를 만들어 붙인다. `form`의 칸은 name, file 이다. */
export function attachFile(applicationId: number, docType: DocType, form: FormData) {
  return apiFetch<{ version: { extractFailed: boolean } }>(
    `${documentPath(applicationId, docType)}/files`,
    { method: "POST", body: form },
  );
}

export function detachDocument(applicationId: number, docType: DocType) {
  return apiFetch<void>(documentPath(applicationId, docType), { method: "DELETE" });
}

export type UploadedVersion = {
  id: number;
  versionNo: number;
  fileName: string;
  /** 붙인 문서가 지금 베이스라서 반영할지 물어야 한다. */
  askApplyToBase: boolean;
};

/** 이 공고에만 새 버전을 쌓는다. `form`의 칸은 file 하나다. */
export function uploadApplicationVersion(applicationId: number, docType: DocType, form: FormData) {
  return apiFetch<UploadedVersion>(`${documentPath(applicationId, docType)}/versions`, {
    method: "POST",
    body: form,
  });
}

export type AppliedToBase = {
  documentId: number;
  newVersion: { id: number; versionNo: number };
  /** 새 버전만 쌓고 검토를 시작하지 못했으면 null */
  status: "PROCESSING" | null;
  /** 검토를 시작하지 못한 이유. 서버가 모르는 값을 줄 수도 있다. */
  reviewSkippedReason: string | null;
};

/**
 * 이 공고의 버전을 내 문서의 원래 문서에 새 버전으로 쌓고 AI 검토를 시작한다. 부를 때마다 하나씩 생긴다.
 *
 * 베이스는 아직 바뀌지 않는다. 검토 결과를 확인하고 저장할 때 바뀐다.
 */
export function applyToBase(versionId: number) {
  return apiFetch<AppliedToBase>(`/application-document-versions/${versionId}/apply-to-base`, {
    method: "POST",
  });
}

export function createSchedule(applicationId: number, schedule: ScheduleInput) {
  return apiFetch<SavedSchedule>(`/applications/${applicationId}/schedules`, {
    method: "POST",
    body: JSON.stringify(schedule),
    timeoutMs: QUICK_TIMEOUT_MS,
  });
}

export function updateSchedule(id: number, schedule: ScheduleInput) {
  return apiFetch<SavedSchedule>(`/schedules/${id}`, {
    method: "PATCH",
    body: JSON.stringify(schedule),
    timeoutMs: QUICK_TIMEOUT_MS,
  });
}

export function deleteSchedule(id: number) {
  return apiFetch<void>(`/schedules/${id}`, { method: "DELETE", timeoutMs: QUICK_TIMEOUT_MS });
}
