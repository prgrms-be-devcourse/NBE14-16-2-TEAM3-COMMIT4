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
