"use client";

import { useRouter } from "next/navigation";

const AUTH_PATHS = ["/login", "/signup"];

/** 로그인이나 회원가입 화면으로 보낸다. 끝나면 돌아올 수 있게 보던 주소를 `next`에 담는다. 두 화면 사이를 오갈 때는 있던 `next`를 넘긴다. */
export function useGoToLogin() {
  const router = useRouter();
  return (path: "/login" | "/signup") => {
    const { pathname, search } = window.location;
    const next = AUTH_PATHS.includes(pathname)
      ? new URLSearchParams(search).get("next")
      : pathname + search;
    router.push(next ? `${path}?next=${encodeURIComponent(next)}` : path);
  };
}
