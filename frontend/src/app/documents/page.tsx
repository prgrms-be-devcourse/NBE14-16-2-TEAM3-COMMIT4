import type { Metadata } from "next";

import { LoginGate } from "@/components/login-gate";
import { PageHead } from "@/components/page-head";

export const metadata: Metadata = { title: "내 문서 | 최최종" };

export default function DocumentsPage() {
  return (
    <LoginGate
      title="내 문서"
      description="이력서, 포트폴리오, 자기소개서를 버전별로 보관해요."
      ability="문서를 올려 버전을 쌓고 비교하고, 베이스 문서를 정할 수 있어요."
      sections={["이력서", "포트폴리오", "자기소개서", "기타"]}
      action="문서 추가"
    >
      {/* 로그인한 뒤의 화면. 담당자가 이 자리를 채운다. */}
      <PageHead title="내 문서" description="이력서, 포트폴리오, 자기소개서를 버전별로 보관해요." />
    </LoginGate>
  );
}
