// 화면 테스트에서 함께 쓰는 지어낸 분석 응답 (API 명세 4-6, 4-7).
import type { AnalysisResult, AnalysisSummary } from "./types";

export function result(overrides: Partial<AnalysisResult> = {}): AnalysisResult {
  return {
    id: 31,
    postingId: 7,
    applicationId: null,
    status: "DONE",
    unavailableReason: null,
    requiredMatchRate: 50,
    verdict: "ALMOST",
    items: [
      {
        requirementId: 501,
        kind: "REQUIRED",
        result: "CONFIRMED",
        postingQuote: "Java로 서버를 개발한 경험",
        evidence: { docType: "RESUME", quote: "Spring Boot 결제 서버를 운영했습니다." },
        suggestion: null,
      },
      {
        requirementId: 502,
        kind: "REQUIRED",
        result: "NOT_FOUND",
        postingQuote: "JUnit 사용 경험",
        evidence: null,
        suggestion: { docType: "RESUME", text: "해 본 적이 있다면 프로젝트 설명에 적어 주세요." },
      },
      {
        requirementId: 503,
        kind: "PREFERRED",
        result: "CONFIRMED",
        postingQuote: "Redis를 써 본 경험",
        evidence: { docType: "PORTFOLIO", quote: "Redis 락으로 해결했습니다." },
        suggestion: null,
      },
      {
        requirementId: 504,
        kind: "TALENT",
        result: "HARD_TO_CONFIRM",
        postingQuote: "협업",
        evidence: null,
        suggestion: null,
      },
    ],
    documents: [
      { docType: "RESUME", label: "이력서 v3", fileAvailable: true },
      { docType: "PORTFOLIO", label: "포트폴리오 v2", fileAvailable: false },
    ],
    createdAt: "2026-12-20T15:58:00+09:00",
    ...overrides,
  };
}

export function summary(id: number, overrides: Partial<AnalysisSummary> = {}): AnalysisSummary {
  return {
    id,
    postingId: 7,
    companyName: "데일리랩",
    postingTitle: `백엔드 개발자 ${id}`,
    status: "DONE",
    requiredMatchRate: 75,
    verdict: "GOOD",
    documentLabels: ["이력서 v3", "포트폴리오 v2"],
    createdAt: "2026-12-20T15:58:00+09:00",
    ...overrides,
  };
}
