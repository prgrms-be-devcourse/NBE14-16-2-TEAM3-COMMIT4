import { HealthStatus } from "@/components/health-status";

export default function Home() {
  return (
    <section className="flex flex-col gap-4">
      <h1 className="text-2xl font-semibold">서류핏</h1>
      <p className="text-zinc-600">지원한 공고와 서류를 함께 관리하는 서비스입니다.</p>
      <div>
        <HealthStatus />
      </div>
    </section>
  );
}
