import type { Metadata } from "next";
import { Suspense } from "react";

import { Loading } from "../_components/load-state";
import { JobDetailLoader } from "./job-detail-loader";

export const metadata: Metadata = { title: "공고 | 최최종" };

export default function JobPage({ params }: PageProps<"/jobs/[id]">) {
  // id 는 요청이 와야 알 수 있으므로 Suspense 안에서 읽는다.
  return (
    <Suspense fallback={<Loading />}>
      {params.then(({ id }) => (
        <JobDetailLoader id={id} />
      ))}
    </Suspense>
  );
}
