import type { Metadata } from "next";
import { Suspense } from "react";

import { LoginGate } from "@/components/login-gate";

import { Loading } from "../../jobs/_components/load-state";
import { ApplicationDetailLoader } from "./application-detail-loader";

export const metadata: Metadata = { title: "지원 상세 | 최최종" };

export default function ApplicationPage({ params }: PageProps<"/applications/[id]">) {
  return (
    <LoginGate
      title="지원 상세"
      description="담은 공고의 진행 단계와 붙인 문서를 관리해요."
      ability="공고마다 문서를 붙이고, 진행 단계와 일정을 한곳에서 볼 수 있어요."
      sections={["진행 단계", "붙인 문서", "맞춤 서류 분석"]}
    >
      {/* id 는 요청이 와야 알 수 있으므로 Suspense 안에서 읽는다. */}
      <Suspense fallback={<Loading />}>
        {params.then(({ id }) => (
          <ApplicationDetailLoader id={id} />
        ))}
      </Suspense>
    </LoginGate>
  );
}
