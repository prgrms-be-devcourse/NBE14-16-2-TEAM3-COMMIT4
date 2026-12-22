import "./globals.css";

import type { Metadata } from "next";

import { SiteHeader } from "@/components/site-header";

import { Providers } from "./providers";

export const metadata: Metadata = {
  title: "서류핏",
  description: "지원한 공고와 서류를 함께 관리하는 서비스",
};

export default function RootLayout({ children }: LayoutProps<"/">) {
  return (
    <html lang="ko" className="h-full antialiased">
      <body className="flex min-h-full flex-col">
        <Providers>
          <SiteHeader />
          <main className="mx-auto w-full max-w-5xl flex-1 px-4 py-8">{children}</main>
        </Providers>
      </body>
    </html>
  );
}
