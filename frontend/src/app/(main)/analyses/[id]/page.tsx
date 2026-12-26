import type { Metadata } from "next";
import { Suspense } from "react";

import { LoginGate } from "@/components/login-gate";

import { Loading } from "../../jobs/_components/load-state";
import { AnalysisResultLoader } from "./analysis-result-loader";

export const metadata: Metadata = { title: "분석 결과 | 최최종" };

export default function AnalysisPage({ params }: PageProps<"/analyses/[id]">) {
  return (
    <LoginGate
      title="분석 결과"
      description="공고의 요건을 내 문서와 비교한 결과예요."
      ability="내가 분석한 결과를 근거와 함께 다시 볼 수 있어요."
      sections={["필수 요건별 결과", "보완 제안"]}
    >
      {/* id 는 요청이 와야 알 수 있으므로 Suspense 안에서 읽는다. */}
      <Suspense fallback={<Loading />}>
        {params.then(({ id }) => (
          <AnalysisResultLoader id={id} />
        ))}
      </Suspense>
    </LoginGate>
  );
}
