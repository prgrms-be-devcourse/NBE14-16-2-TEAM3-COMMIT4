import type { Metadata } from "next";

import { LoginGate } from "@/components/login-gate";
import { PageHead } from "@/components/page-head";

export const metadata: Metadata = { title: "지원 현황 | 최최종" };

export default function ApplicationsPage() {
  return (
    <LoginGate
      title="지원 현황"
      description="담은 공고와 진행 상태를 관리해요."
      ability="담은 공고의 상태를 바꾸고, 공고마다 붙인 문서와 일정을 정리할 수 있어요."
      sections={["진행 단계", "붙인 문서", "맞춤 서류 분석"]}
    >
      {/* 로그인한 뒤의 화면. 담당자가 이 자리를 채운다. */}
      <PageHead title="지원 현황" description="담은 공고와 진행 상태를 관리해요." />
    </LoginGate>
  );
}
