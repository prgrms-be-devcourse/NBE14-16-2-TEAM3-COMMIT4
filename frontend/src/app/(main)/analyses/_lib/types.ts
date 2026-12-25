// 지난 분석 목록(`GET /analyses`), 결과(`GET /analyses/{id}`), 진행 상태(`GET /analyses/current`)의 응답 타입.

export type AnalysisStatus = "DONE" | "UNAVAILABLE";
export type AnalysisVerdict = "GOOD" | "ALMOST" | "NEEDS_WORK";
export type ItemResult = "CONFIRMED" | "NEEDS_CHECK" | "NOT_FOUND" | "HARD_TO_CONFIRM";
export type RequirementKind = "REQUIRED" | "PREFERRED" | "TALENT";
export type DocType = "RESUME" | "PORTFOLIO" | "COVER_LETTER";

export type AnalysisItem = {
  /** 공고 요건을 다시 정리하면 null 이 된다. */
  requirementId: number | null;
  kind: RequirementKind;
  result: ItemResult;
  postingQuote: string | null;
  evidence: { docType: DocType | null; quote: string | null } | null;
  suggestion: { docType: DocType | null; text: string } | null;
};

export type AnalysisResult = {
  id: number;
  postingId: number;
  applicationId: number | null;
  status: AnalysisStatus;
  unavailableReason: string | null;
  /** 분석 불가면 null */
  requiredMatchRate: number | null;
  verdict: AnalysisVerdict | null;
  items: AnalysisItem[];
  documents: { docType: DocType; label: string; fileAvailable: boolean }[];
  createdAt: string;
};

export type AnalysisSummary = {
  id: number;
  postingId: number;
  companyName: string;
  postingTitle: string;
  status: AnalysisStatus;
  requiredMatchRate: number | null;
  verdict: AnalysisVerdict | null;
  documentLabels: string[];
  createdAt: string;
};

/** 지금 돌고 있거나 가장 최근에 끝난 분석. 분석한 적이 없으면 null 이다. */
export type AnalysisCurrent = {
  /** 공고가 지워지면 null 이다. */
  postingId: number | null;
  status: "PENDING" | "DONE" | "UNAVAILABLE" | "FAILED";
} | null;

export type AiUsage = { limit: number; remaining: number };
