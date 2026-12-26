import type { Metadata } from "next";
import { Suspense } from "react";

import { JobList } from "./_components/job-list";
import { Loading } from "./_components/load-state";

export const metadata: Metadata = { title: "공고 | 최최종" };

export default function JobsPage() {
  // 주소의 조건(useSearchParams)은 요청이 와야 알 수 있다.
  return (
    <Suspense fallback={<Loading />}>
      <JobList />
    </Suspense>
  );
}
