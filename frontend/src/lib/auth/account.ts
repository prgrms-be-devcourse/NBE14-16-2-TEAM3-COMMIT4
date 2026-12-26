import { queryOptions } from "@tanstack/react-query";

import { apiFetch } from "@/lib/api/client";
import { isNotSent, isTimeout, QUICK_TIMEOUT_MS, sendRequest } from "@/lib/api/request";
import { changeCookie, currentAccessToken, getAccessToken } from "@/lib/auth/token";
import type { Theme } from "@/lib/theme";

/** 내 계정(명세 1-10) */
export type MyAccount = {
  id: number;
  email: string;
  nickname: string;
  emailVerified: boolean;
  /** `010-1234-5678` 모양. 인증한 적이 없으면 null */
  phoneNumber: string | null;
  phoneVerified: boolean;
  socialProvider: "KAKAO" | "NAVER" | "GOOGLE" | null;
  hasPassword: boolean;
  theme: Theme;
  aiConsented: boolean;
  careerProfileFilled: boolean;
};

/** 한 번은 저절로 다시 읽는다. 답이 없던 것이면 이미 오래 기다렸으므로 바로 알린다. */
export const retryUnlessTimeout = (count: number, error: Error) =>
  count < 1 && !isTimeout(error) && !isNotSent(error);

const timeoutMs = QUICK_TIMEOUT_MS;

export const fetchAccount = (signal?: AbortSignal) =>
  apiFetch<MyAccount>("/users/me", { signal, timeoutMs });

/** 늦게 온 응답이 다음에 로그인한 사람에게 보이지 않도록 회원마다 따로 둔다. */
export const accountQuery = (userId: number) =>
  queryOptions({
    queryKey: ["me", userId],
    queryFn: ({ signal }) => fetchAccount(signal),
    retry: retryUnlessTimeout,
  });

/** 1-11. 바꿀 칸만 보낸다. */
export const updateAccount = (body: { nickname?: string; theme?: Theme }) =>
  apiFetch<MyAccount>("/users/me", { method: "PATCH", body: JSON.stringify(body), timeoutMs });

/** 1-12. 다른 기기는 모두 로그아웃되고, 이 기기는 새 Refresh 쿠키를 받는다. */
export async function changePassword(body: {
  currentPassword: string;
  newPassword: string;
  newPasswordConfirm: string;
}) {
  await getAccessToken(); // 만료가 가까우면 먼저 새로 받는다.
  await changeCookie(() =>
    sendRequest<void>(
      "/users/me/password",
      { method: "PATCH", body: JSON.stringify(body), timeoutMs },
      currentAccessToken(),
    ),
  );
}

/** 1-13. 되돌릴 수 없다. */
export const withdraw = () => apiFetch<void>("/users/me", { method: "DELETE", timeoutMs });
