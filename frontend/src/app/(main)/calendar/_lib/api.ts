// 캘린더 API(API 명세 6장).
import { apiFetch } from "@/lib/api/client";

import type { Schedule } from "../../applications/_lib/api";
import type { ApplicationStatus } from "../../jobs/_lib/types";

export type CalendarLayer = "MY" | "RECOMMENDED" | "ALL";

export type CalendarEvent = {
  type: "SCHEDULE" | "DEADLINE";
  layer: CalendarLayer;
  /** `YYYY-MM-DD` */
  date: string;
  /** `HH:mm`. 마감이나 시간을 정하지 않은 일정은 null */
  startTime: string | null;
  endTime: string | null;
  title: string;
  /** 마감이면 null */
  scheduleKind: Schedule["kind"] | null;
  /** 담지 않은 공고의 마감이면 null */
  applicationId: number | null;
  postingId: number;
  applicationStatus: ApplicationStatus | null;
  /** 내 다른 일정과 시간이 겹치는지. 마감이면 null */
  hasOverlap: boolean | null;
};

/** 날짜 순, 시간 순(시간 없는 것은 뒤)으로 온다. */
export function fetchCalendar(
  from: string,
  to: string,
  layers: CalendarLayer[],
  signal: AbortSignal,
) {
  // 비워 보내면 서버가 기본 층으로 답하므로, 모두 껐을 때는 부르지 않는다.
  const params = new URLSearchParams({ from, to, layers: layers.join(",") });
  return apiFetch<{ events: CalendarEvent[] }>(`/calendar?${params}`, { signal });
}
