// 지원 API(`GET /applications`, `GET /applications/board`, `PATCH /applications/{id}/status`).
import { apiFetch } from "@/lib/api/client";
import { QUICK_TIMEOUT_MS } from "@/lib/api/request";
import type { CursorPageResponse } from "@/lib/api/types";

import { DOC_TYPE_NAMES } from "../../analyses/_lib/format";
import type { DocType } from "../../analyses/_lib/types";
import { APPLICATION_STATUSES } from "../../jobs/_lib/format";
import type { ApplicationStatus, PostingStatus } from "../../jobs/_lib/types";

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

export function changeStatus(id: number, status: ApplicationStatus, confirmNoDocuments: boolean) {
  return apiFetch(`/applications/${id}/status`, {
    method: "PATCH",
    body: JSON.stringify({ status, confirmNoDocuments }),
    timeoutMs: QUICK_TIMEOUT_MS,
  });
}
