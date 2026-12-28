// 분석 API 의 응답 타입. 목록(`GET /analyses`), 결과, 진행 상태, 분석 창 처음 값, 분석 요청.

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
  /** DONE, UNAVAILABLE 일 때만 있다. */
  analysisId: number | null;
  /** PENDING 이면 null */
  finishedAt: string | null;
  /** 시간으로 어림한 값. FAILED 면 null */
  progressPercent: number | null;
} | null;

export type AiUsage = { limit: number; remaining: number };

/** id 는 `source` 안에서만 겹치지 않아 둘을 함께 쓴다. */
export type DocumentSelection = {
  source: "DOCUMENT_VERSION" | "APPLICATION_VERSION";
  versionId: number;
};

export type DocumentOption = DocumentSelection & {
  label: string;
  /** 글자를 못 읽은 파일이면 false. 분석 대상으로 고를 수 없다. */
  readable: boolean;
};

export type AnalysisOptions = {
  postingId: number;
  defaults: Record<DocType, DocumentOption | null>;
  choices: Record<DocType, DocumentOption[]>;
  usage: AiUsage;
  aiConsentRequired: boolean;
};

export type AnalysisStart = {
  postingId: number;
  /** 종류의 값이 null 이면 보내지 않는다. */
  documents: Record<DocType, DocumentSelection | null>;
  /** 저장된 결과가 있어도 새로 분석한다. 빼면 false */
  forceNew?: boolean;
};

/** 저장된 결과를 다시 쓰면 그 결과가, 새로 시작하면 진행 상태가 온다. */
export type AnalysisStarted =
  { reused: true; id: number } | { reused: false; postingId: number; startedAt: string };
