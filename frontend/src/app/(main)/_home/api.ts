import { apiFetch } from "@/lib/api/client";

import type { Schedule } from "../applications/_lib/api";
import type { ApplicationStatus, PostingSummary } from "../jobs/_lib/types";

type ScheduleOrDeadline =
  | { type: "SCHEDULE"; scheduleKind: Schedule["kind"]; applied: null }
  | { type: "DEADLINE"; scheduleKind: null; applied: boolean };

export type HomeItem = {
  type: ScheduleOrDeadline["type"];
  /** `HH:mm`. 마감이나 시간을 정하지 않은 일정은 null */
  startTime: string | null;
  title: string;
  applicationId: number;
};

export type UpcomingItem = ScheduleOrDeadline & {
  title: string;
  /** `YYYY-MM-DD` */
  date: string;
  startTime: string | null;
  applicationId: number;
};

export type Day = {
  date: string;
  isToday: boolean;
  isWeekend: boolean;
  /** 서버가 3개까지만 주고 나머지는 `moreCount` 로 센다. */
  items: HomeItem[];
  moreCount: number;
};

export type StepKey = "UPLOAD_RESUME" | "CAREER_PROFILE" | "SAVE_POSTING" | "ADD_SCHEDULE";

export type Step = { key: StepKey; done: boolean; blockedReason: "NO_SAVED_POSTING" | null };

export type Home = {
  nickname: string;
  isFirstVisit: boolean;
  headline: {
    nextItem: (HomeItem & { date: string }) | null;
    weekCount: number;
    todayCount: number;
  };
  onboarding: { show: boolean; steps: Step[]; doneCount: number };
  summary: {
    preparingCount: number;
    inProgressCount: number;
    deadlineWithin7DaysCount: number;
    schedulesWithin7DaysCount: number;
  };
  /** 첫 날이 서버의 오늘이다. */
  week: Day[];
  upcoming: UpcomingItem[];
  statusCounts: Record<ApplicationStatus, number>;
  recommendations: {
    conditionText: string | null;
    items: PostingSummary[];
    unavailableReason:
      "CAREER_PROFILE_REQUIRED" | "BASE_RESUME_REQUIRED" | "NO_RECOMMENDATIONS" | null;
  };
};

export function fetchHome(signal: AbortSignal) {
  return apiFetch<Home>("/home", { signal });
}
