import type { Metadata } from "next";

import { LoginGate } from "@/components/login-gate";

import { Notifications } from "./notifications";

export const metadata: Metadata = { title: "알림 | 최최종" };

export default function NotificationsPage() {
  return (
    <LoginGate
      title="알림"
      description="마감과 일정, 새 추천 공고를 알려 줘요."
      ability="일정과 담은 공고의 마감, 새 추천 공고 알림을 받을 수 있어요."
      sections={["알림 목록"]}
    >
      <Notifications />
    </LoginGate>
  );
}
