// 애플 기기가 아니면 쓰는 글꼴. 잘게 나뉘어 있어 화면에 나온 글자의 조각만 받는다.
import "pretendard/dist/web/variable/pretendardvariable-dynamic-subset.css";
// 순서가 중요하다: 값(tokens)을 먼저, 그 값을 쓰는 부품(components)을 다음에 불러온다.
import "@/styles/tokens.css";
import "@/styles/components.css";

import type { Metadata } from "next";
import { Suspense } from "react";

import { EnterMotion } from "@/components/enter-motion";
import { SiteHeader } from "@/components/site-header";
import { THEME_SCRIPT } from "@/lib/theme";

import { Providers } from "./providers";

export const metadata: Metadata = {
  title: "최최종",
  description: "지원한 공고와 서류를 함께 관리하는 서비스",
};

export default function RootLayout({ children }: LayoutProps<"/">) {
  return (
    // THEME_SCRIPT가 React보다 먼저 data-theme을 바꾸므로 서버와 다른 것을 허용한다.
    <html lang="ko" data-theme="light" suppressHydrationWarning>
      <head>
        <script dangerouslySetInnerHTML={{ __html: THEME_SCRIPT }} />
      </head>
      <body>
        <Providers>
          <div className="app-shell">
            <SiteHeader />
            <main>{children}</main>
          </div>
          <Suspense>
            <EnterMotion />
          </Suspense>
        </Providers>
      </body>
    </html>
  );
}
