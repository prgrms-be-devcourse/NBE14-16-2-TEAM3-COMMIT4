import type { ReactNode } from "react";

import { SiteHeader } from "./site-header";

/** 위쪽 메뉴와 본문 틀. 로그인 화면들(`app/(auth)`)을 뺀 모든 화면이 쓴다. */
export function MainFrame({ children }: { children: ReactNode }) {
  return (
    <div className="app-shell">
      <SiteHeader />
      <main>{children}</main>
    </div>
  );
}
