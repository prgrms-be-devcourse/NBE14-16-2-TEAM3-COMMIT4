import { apiFetch } from "@/lib/api/client";
import type { CursorPageResponse } from "@/lib/api/types";

import type { DocType as BaseDocType } from "../../analyses/_lib/types";

export type DocType = BaseDocType | "ETC";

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
  return apiFetch<{ documentId: number; version: { extractFailed: boolean } }>("/documents", {
    method: "POST",
    body: form,
  });
}
