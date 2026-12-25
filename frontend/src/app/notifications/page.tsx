import type { Metadata } from "next";

import { LoginGate } from "@/components/login-gate";
import { PageHead } from "@/components/page-head";

export const metadata: Metadata = { title: "알림 | 최최종" };

export default function NotificationsPage() {
  return (
    <LoginGate
      title="알림"
      description="마감과 일정, 새 추천 공고를 알려 줘요."
      ability="일정과 담은 공고의 마감, 새 추천 공고 알림을 받을 수 있어요."
      sections={["알림 목록"]}
    >
      {/* 로그인한 뒤의 화면. 담당자가 이 자리를 채운다. */}
      <PageHead title="알림" description="마감과 일정, 새 추천 공고를 알려 줘요." />
    </LoginGate>
  );
}
