"use client";

import { QueryClient, QueryClientProvider } from "@tanstack/react-query";
import { type ReactNode, useState } from "react";

/** 화면 전체에서 함께 쓰는 설정(TanStack Query 등)을 감싼다. */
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

  return <QueryClientProvider client={queryClient}>{children}</QueryClientProvider>;
}
