import type { Metadata } from "next";
import { Suspense } from "react";

import { LoginGate } from "@/components/login-gate";

import { Calendar } from "./_components/calendar";

export const metadata: Metadata = { title: "캘린더 | 최최종" };

export default function CalendarPage() {
  return (
    <LoginGate
      title="캘린더"
      description="내 일정과 공고 마감을 달력으로 봐요."
      ability="면접, 코딩 테스트, 담은 공고의 마감을 달력 하나에서 볼 수 있어요."
      sections={["달력", "그날의 일정"]}
    >
      {/* 주소의 날짜는 브라우저에서만 읽는다. */}
      <Suspense>
        <Calendar />
      </Suspense>
    </LoginGate>
  );
}
