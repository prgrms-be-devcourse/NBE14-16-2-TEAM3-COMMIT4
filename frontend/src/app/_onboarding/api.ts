import { queryOptions } from "@tanstack/react-query";

import { apiFetch } from "@/lib/api/client";
import { QUICK_TIMEOUT_MS, SLOW_TIMEOUT_MS } from "@/lib/api/request";
import { retryUnlessTimeout } from "@/lib/auth/account";
import { requireSameUser } from "@/lib/auth/token";

type Onboarding = {
  phoneVerified: boolean;
  careerProfileFilled: boolean;
  hasBaseResume: boolean;
};

/** 0-C. 시작하기 창을 어느 단계부터 보여 줄지 정한다. */
export const onboardingQuery = (userId: number) =>
  queryOptions({
    queryKey: ["onboarding", userId],
    queryFn: ({ signal }) =>
      apiFetch<Onboarding>("/users/me/onboarding", { signal, timeoutMs: QUICK_TIMEOUT_MS }),
    retry: retryUnlessTimeout,
    staleTime: 0,
  });

/** 0-A. 다시 부르면 새 코드를 보내고 앞의 코드는 쓸 수 없게 된다. */
export const sendPhoneCode = (userId: number, phoneNumber: string) =>
  whileSameUser(userId, () =>
    apiFetch<void>("/users/me/phone/codes", {
      method: "POST",
      body: JSON.stringify({ phoneNumber }),
      timeoutMs: SLOW_TIMEOUT_MS,
    }),
  );

/** 0-B */
export const verifyPhone = (userId: number, phoneNumber: string, code: string) =>
  whileSameUser(userId, () =>
    apiFetch<void>("/users/me/phone/verify", {
      method: "POST",
      body: JSON.stringify({ phoneNumber, code }),
      timeoutMs: QUICK_TIMEOUT_MS,
    }),
  );

/** 기다리는 사이에 다른 사람이 로그인하면 결과가 무엇이든 `SESSION_CHANGED`로 끝낸다. */
async function whileSameUser<T>(userId: number, send: () => Promise<T>): Promise<T> {
  requireSameUser(userId);
  try {
    return await send();
  } finally {
    requireSameUser(userId);
  }
}
