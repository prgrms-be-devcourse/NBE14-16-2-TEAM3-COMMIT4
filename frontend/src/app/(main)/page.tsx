import { HealthStatus } from "@/components/health-status";
import { LoginGate } from "@/components/login-gate";
import { PageHead } from "@/components/page-head";

export default function Home() {
  return (
    <LoginGate
      title="홈"
      description="다가오는 일정과 지원 현황을 한곳에서 챙겨요."
      ability="다가오는 일정, 지원 현황, 내 서류와 맞는 공고를 한눈에 볼 수 있어요."
      sections={["다가오는 7일", "다가오는 일정", "지원 현황", "내 서류와 맞는 공고"]}
      action="일정 등록"
    >
      {/* 로그인한 뒤의 화면. 담당자가 이 자리를 채운다. */}
      <PageHead title="홈" description="다가오는 일정과 지원 현황을 한곳에서 챙겨요." />
      <HealthStatus />
    </LoginGate>
  );
}
