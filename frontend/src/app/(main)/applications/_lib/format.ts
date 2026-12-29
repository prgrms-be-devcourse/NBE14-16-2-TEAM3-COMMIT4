import type { Schedule } from "./api";

export const SCHEDULE_KINDS: Record<Schedule["kind"], { name: string; tone: string }> = {
  CODING_TEST: { name: "코딩 테스트", tone: "tone-notice" },
  INTERVIEW: { name: "면접", tone: "tone-info" },
  ETC: { name: "기타", tone: "tone-neutral" },
};
