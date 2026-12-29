import type { Metadata } from "next";
import { Suspense } from "react";

import { LoginGate } from "@/components/login-gate";

import { Loading } from "../../jobs/_components/load-state";
import { DocumentLoader } from "./document-loader";

export const metadata: Metadata = { title: "문서 상세 | 최최종" };

export default function DocumentPage({ params }: PageProps<"/documents/[id]">) {
  return (
    <LoginGate
      title="문서 상세"
      description="문서의 버전을 쌓고 비교해요."
      ability="버전을 쌓고 비교하고, 베이스로 정할 수 있어요."
      sections={["버전 기록", "이 문서를 붙인 지원"]}
    >
      {/* id 는 요청이 와야 알 수 있으므로 Suspense 안에서 읽는다. */}
      <Suspense fallback={<Loading />}>
        {params.then(({ id }) => (
          <DocumentLoader id={id} />
        ))}
      </Suspense>
    </LoginGate>
  );
}
