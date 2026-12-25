"use client";

import { useRouter } from "next/navigation";

/** 로그인이나 회원가입 화면으로 보낸다. 끝나면 돌아올 수 있게 보던 주소를 `next`에 담는다. */
export function useGoToLogin() {
  const router = useRouter();
  return (path: "/login" | "/signup") => {
    const here = window.location.pathname + window.location.search;
    router.push(`${path}?next=${encodeURIComponent(here)}`);
  };
}
