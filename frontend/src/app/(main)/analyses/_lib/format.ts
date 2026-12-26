// 분석 화면에서 값을 사람이 읽는 말로 바꾼다. 글은 API 명세 0-6 을 따른다.
import type { AnalysisVerdict, DocType, ItemResult, RequirementKind } from "./types";

export const VERDICT_NAMES: Record<AnalysisVerdict, string> = {
  GOOD: "지원하기 좋아요",
  ALMOST: "조금만 보완하면 돼요",
  NEEDS_WORK: "보완이 필요해요",
};

const RESULT_NAMES: Record<ItemResult, { name: string; tone: string }> = {
  CONFIRMED: { name: "근거 확인", tone: "tone-success" },
  NEEDS_CHECK: { name: "추가 확인 필요", tone: "tone-warning" },
  NOT_FOUND: { name: "근거를 찾지 못함", tone: "tone-danger" },
  HARD_TO_CONFIRM: { name: "확인 어려움", tone: "tone-neutral" },
};

/** 우대사항과 인재상은 갖춰야 하는 조건이 아니라서 `CONFIRMED` 를 "경험 있음"으로 적는다. */
export function resultName(result: ItemResult, kind: RequirementKind) {
  const { name, tone } = RESULT_NAMES[result];
  return { name: result === "CONFIRMED" && kind !== "REQUIRED" ? "경험 있음" : name, tone };
}

export const DOC_TYPE_NAMES: Record<DocType, string> = {
  RESUME: "이력서",
  PORTFOLIO: "포트폴리오",
  COVER_LETTER: "자기소개서",
};

const KST_OFFSET_MS = 9 * 60 * 60 * 1000;

/** "12.20 15:58". 보는 곳의 시간대와 상관없이 한국 시간으로 적는다. */
export function analyzedAt(createdAt: string) {
  const kst = new Date(Date.parse(createdAt) + KST_OFFSET_MS).toISOString();
  return `${kst.slice(5, 7)}.${kst.slice(8, 10)} ${kst.slice(11, 16)}`;
}
