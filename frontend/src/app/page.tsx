import { HealthStatus } from "@/components/health-status";

export default function Home() {
  return (
    <>
      <div className="page-head">
        <div>
          <h1>최최종</h1>
          <p className="text-sub">지원한 공고와 서류를 함께 관리하는 서비스입니다.</p>
        </div>
      </div>
      <HealthStatus />
    </>
  );
}
