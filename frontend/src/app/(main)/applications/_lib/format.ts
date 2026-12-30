import type { DeletePreview, Schedule } from "./api";

export const SCHEDULE_KINDS: Record<Schedule["kind"], { name: string; tone: string }> = {
  CODING_TEST: { name: "코딩 테스트", tone: "tone-notice" },
  INTERVIEW: { name: "면접", tone: "tone-info" },
  ETC: { name: "기타", tone: "tone-neutral" },
};

/** 함께 지워지는 것을 있는 것만 적는다. 진행 기록은 담을 때부터 한 줄이 있다. */
export function lostWith(preview: DeletePreview) {
  const lost = [
    ["진행 기록", preview.historyCount],
    ["일정", preview.scheduleCount],
    ["붙인 문서", preview.attachedDocumentCount],
    ["이 공고에서 고친 버전", preview.applicationVersionCount],
    ["분석 결과", preview.analysisCount],
  ] as const;
  return lost
    .filter(([, count]) => count > 0)
    .map(([name, count]) => `${name} ${count}개`)
    .join(", ");
}
