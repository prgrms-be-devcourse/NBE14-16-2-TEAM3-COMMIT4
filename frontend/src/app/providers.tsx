"use client";

import { QueryClient, QueryClientProvider } from "@tanstack/react-query";
import { type ReactNode, useState } from "react";

import { OnboardingProvider } from "@/app/_onboarding/onboarding";
import { LoginPromptProvider } from "@/components/login-prompt";
import { ThemeKeeper } from "@/components/theme-keeper";
import { ToastProvider } from "@/components/toast";
import { SessionProvider } from "@/lib/auth/session";
import { SessionKeeper } from "@/lib/auth/session-keeper";

/** 화면 전체에서 함께 쓰는 설정(TanStack Query, 로그인한 회원, 알림 글, 로그인 안내 창, 시작하기 창)을 감싼다. */
export function Providers({ children }: { children: ReactNode }) {
  // 요청마다 새로 만들지 않도록 처음 한 번만 만든다.
  const [queryClient] = useState(
    () =>
      new QueryClient({
        defaultOptions: {
          queries: {
            staleTime: 60 * 1000,
            retry: 1,
            refetchOnWindowFocus: false,
          },
        },
      }),
  );

  return (
    <QueryClientProvider client={queryClient}>
      <SessionProvider restoring>
        <SessionKeeper />
        <ToastProvider>
          <ThemeKeeper />
          <LoginPromptProvider>
            <OnboardingProvider>{children}</OnboardingProvider>
          </LoginPromptProvider>
        </ToastProvider>
      </SessionProvider>
    </QueryClientProvider>
  );
}
