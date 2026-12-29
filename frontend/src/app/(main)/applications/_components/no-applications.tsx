import Link from "next/link";

import { EmptyState } from "@/components/empty-state";

/** 담은 공고가 하나도 없을 때. 보드와 목록이 함께 쓴다. */
export function NoApplications() {
  return (
    <div className="card">
      <EmptyState title="아직 담은 공고가 없어요" description="공고를 담으면 준비 중으로 들어와요.">
        <Link href="/jobs" className="btn sm primary">
          공고 보러 가기
        </Link>
      </EmptyState>
    </div>
  );
}
