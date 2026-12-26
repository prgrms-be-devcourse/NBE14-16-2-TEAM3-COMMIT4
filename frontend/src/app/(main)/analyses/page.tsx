import type { Metadata } from "next";

import { LoginGate } from "@/components/login-gate";
import { PageHead } from "@/components/page-head";

import { AnalysisList } from "./_components/analysis-list";

export const metadata: Metadata = { title: "AI 분석 | 최최종" };

export default function AnalysesPage() {
  return (
    <LoginGate
      title="AI 분석"
      description="공고의 요건을 내 문서와 비교해 근거와 함께 알려 줘요."
      ability="공고의 필수 요건과 내 문서를 비교한 결과를 모아 볼 수 있어요."
      sections={["지난 분석"]}
    >
      <PageHead
        title="AI 분석"
        description="공고의 요건을 내 문서와 비교해 근거와 함께 알려 줘요."
      />
      <AnalysisList />
    </LoginGate>
  );
}
