import { useQuery } from "@tanstack/react-query";
import Link from "next/link";

import { PageHead } from "@/components/page-head";

import { fetchPosting, retryServerError } from "../../jobs/_lib/api";
import { AnalyzeButton } from "../_components/analyze-button";
import { analyzedAt } from "../_lib/format";
import type { AnalysisResult } from "../_lib/types";

/** 화면 머리. 결과 API 는 공고의 id 만 주므로 회사와 제목은 공고에서 읽고, 못 읽으면 뺀다. */
export function AnalysisHead({ result }: { result: AnalysisResult }) {
  const posting = useQuery({
    queryKey: ["posting", String(result.postingId)],
    queryFn: ({ signal }) => fetchPosting(String(result.postingId), signal),
    retry: retryServerError,
  });
  const description = [
    posting.data?.company.name,
    posting.data?.title,
    `${analyzedAt(result.createdAt)}에 분석`,
  ]
    .filter(Boolean)
    .join(" · ");

  return (
    <PageHead title="분석 결과" description={description}>
      <Link href="/analyses" className="btn">
        지난 분석
      </Link>
      {/* 지원 상세 화면(/applications/[id])이 생기면 잇는다. */}
      {result.applicationId !== null && (
        <button type="button" className="btn" disabled>
          지원 상세
        </button>
      )}
      <AnalyzeButton postingId={result.postingId} again />
    </PageHead>
  );
}
