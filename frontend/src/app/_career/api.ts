import { type QueryClient, queryOptions } from "@tanstack/react-query";

import type { CompanySize, JobCategory, Reference } from "@/app/(main)/jobs/_lib/types";
import { apiFetch } from "@/lib/api/client";
import { QUICK_TIMEOUT_MS } from "@/lib/api/request";
import { retryUnlessTimeout } from "@/lib/auth/account";
import { requireSameUser } from "@/lib/auth/token";

export type Education = "HIGH" | "ASSOCIATE" | "BACHELOR" | "MASTER" | "DOCTOR";
/** `maxScore`가 null이면 점수를 넣을 수 없는 스킬이다. */
export type Skill = Reference & { maxScore: number | null };

/** 커리어 프로필(명세 0-D). 저장한 적이 없으면 빈 배열과 null이 온다. */
export type CareerProfile = {
  jobCategories: JobCategory[];
  /** 경력 연수. 0이면 신입 */
  careerYears: number | null;
  education: Education | null;
  skills: (Skill & { score: number | null })[];
  companySizes: CompanySize[];
  regions: Reference[];
  updatedAt: string | null;
};

export type CareerProfileRequest = Pick<
  CareerProfile,
  "jobCategories" | "careerYears" | "education" | "companySizes"
> & { skills: { id: number; score: number | null }[]; regionIds: number[] };

const PATH = "/users/me/career-profile";
const timeoutMs = QUICK_TIMEOUT_MS;

export const careerProfileQuery = (userId: number) =>
  queryOptions({
    queryKey: ["career-profile", userId],
    queryFn: ({ signal }) => apiFetch<CareerProfile>(PATH, { signal, timeoutMs }),
    retry: retryUnlessTimeout,
    // 다른 기기에서 바꿨을 수 있어 열 때마다 다시 읽는다.
    staleTime: 0,
  });

/** 0-E. 전체를 바꾼다. 기다리는 사이에 다른 사람이 로그인하면 `SESSION_CHANGED`로 끝낸다. */
export async function saveCareerProfile(userId: number, body: CareerProfileRequest) {
  requireSameUser(userId);
  try {
    return await apiFetch<CareerProfile>(PATH, {
      method: "PUT",
      body: JSON.stringify(body),
      timeoutMs,
    });
  } finally {
    requireSameUser(userId);
  }
}

/** 서버가 추천을 다시 계산하는 데 넉넉한 시간 */
const RECALCULATE_MS = 3000;

/**
 * 추천이 들어 있는 공고 목록과 상세, 홈을 새로 받는다.
 *
 * 서버는 저장에 답한 뒤에 따로 계산하고 끝난 것을 알려 주지 않는다. 바로 한 번 받고, 그때 계산이 덜 됐을 수 있어
 * 조금 뒤에 한 번 더 받는다.
 */
export function refreshRecommendations(queryClient: QueryClient) {
  const refresh = () => {
    void queryClient.invalidateQueries({ queryKey: ["postings"] });
    void queryClient.invalidateQueries({ queryKey: ["posting"] });
    void queryClient.invalidateQueries({ queryKey: ["home"] });
  };
  refresh();
  setTimeout(refresh, RECALCULATE_MS);
}
