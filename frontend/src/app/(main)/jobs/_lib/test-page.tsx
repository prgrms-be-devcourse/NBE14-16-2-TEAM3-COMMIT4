// 화면 테스트에서 함께 쓰는 것: 지어낸 서버 응답과 화면 그리기. 실제 서버를 부르지 않는다.
import { QueryClient, QueryClientProvider } from "@tanstack/react-query";
import { render } from "@testing-library/react";
import type { ReactNode } from "react";
import { vi } from "vitest";

import { SessionProvider, type SessionUser } from "@/lib/auth/session";

export function renderPage(page: ReactNode, user: SessionUser | null = null) {
  const client = new QueryClient({ defaultOptions: { queries: { retryDelay: 0 } } });
  return render(
    <QueryClientProvider client={client}>
      <SessionProvider initialUser={user}>{page}</SessionProvider>
    </QueryClientProvider>,
  );
}

export const ok = (data: unknown) => Response.json({ success: true, data });

export const fail = (status: number, code: string, message: string) =>
  Response.json({ error: { code, message } }, { status });

/** `fetch` 를 바꿔 끼운다. 부른 주소는 `/api/v1` 뒤쪽만 모은다. */
export function fakeServer(respond: (url: URL) => Response | Promise<Response>) {
  const calls: string[] = [];
  vi.stubGlobal("fetch", async (input: string, init?: RequestInit) => {
    const url = new URL(input);
    calls.push(decodeURIComponent(url.pathname.replace("/api/v1", "") + url.search));
    if (init?.headers instanceof Headers && init.headers.has("Authorization")) {
      throw new Error("로그인 전에는 토큰을 보내지 않는다");
    }
    return respond(url);
  });
  return calls;
}
