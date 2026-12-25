"use client";

import Link from "next/link";
import type { ReactNode } from "react";

import { type AuthPath, useGoToLogin } from "@/lib/auth/use-go-to-login";

/** 로그인 화면들 사이를 오가는 링크. 로그인한 뒤 돌아갈 주소(`next`)를 잃지 않는다. */
export function AuthLink({ href, children }: { href: AuthPath; children: ReactNode }) {
  const goToLogin = useGoToLogin();
  return (
    <Link
      href={href}
      onNavigate={(event) => {
        event.preventDefault();
        goToLogin(href);
      }}
    >
      {children}
    </Link>
  );
}
