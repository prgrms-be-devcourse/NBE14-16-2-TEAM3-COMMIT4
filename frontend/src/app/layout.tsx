// 순서가 중요하다: 값(tokens)을 먼저, 그 값을 쓰는 부품(components)을 다음에 불러온다.
import "@/styles/tokens.css";
import "@/styles/components.css";

import type { Metadata } from "next";

import { SiteHeader } from "@/components/site-header";

import { Providers } from "./providers";

export const metadata: Metadata = {
  title: "서류핏",
  description: "지원한 공고와 서류를 함께 관리하는 서비스",
};

export default function RootLayout({ children }: LayoutProps<"/">) {
  return (
    <html lang="ko">
      <body>
        <Providers>
          <div className="app-shell">
            <SiteHeader />
            <main>{children}</main>
          </div>
        </Providers>
      </body>
    </html>
  );
}
