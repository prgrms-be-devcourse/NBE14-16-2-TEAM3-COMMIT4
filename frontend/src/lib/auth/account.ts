import { queryOptions } from "@tanstack/react-query";

import { apiFetch } from "@/lib/api/client";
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

/** 늦게 온 응답이 다음에 로그인한 사람에게 보이지 않도록 회원마다 따로 둔다. */
export const accountQuery = (userId: number) =>
  queryOptions({
    queryKey: ["me", userId],
    queryFn: ({ signal }) => apiFetch<MyAccount>("/users/me", { signal }),
  });

const patch = <T>(path: string, body: unknown) =>
  apiFetch<T>(path, { method: "PATCH", body: JSON.stringify(body) });

/** 1-11. 바꿀 칸만 보낸다. */
export const updateAccount = (body: { nickname?: string; theme?: Theme }) =>
  patch<MyAccount>("/users/me", body);

/** 1-12. 다른 기기는 모두 로그아웃된다. */
export const changePassword = (body: {
  currentPassword: string;
  newPassword: string;
  newPasswordConfirm: string;
}) => patch<void>("/users/me/password", body);

/** 1-13. 되돌릴 수 없다. */
export const withdraw = () => apiFetch<void>("/users/me", { method: "DELETE" });
