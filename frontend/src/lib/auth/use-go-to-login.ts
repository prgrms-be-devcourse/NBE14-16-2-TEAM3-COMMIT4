"use client";

import { useRouter } from "next/navigation";

import { currentNext } from "./next-path";

export type AuthPath = "/login" | "/signup" | "/password-reset";

/** 로그인이나 회원가입 화면으로 보낸다. 끝나면 돌아올 수 있게 보던 주소를 `next`에 담는다. */
export function useGoToLogin() {
  const router = useRouter();
  return (path: AuthPath) => {
    const next = currentNext();
    router.push(next ? `${path}?next=${encodeURIComponent(next)}` : path);
  };
}
