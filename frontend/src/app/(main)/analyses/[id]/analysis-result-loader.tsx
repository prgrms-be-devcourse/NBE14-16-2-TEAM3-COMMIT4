"use client";

import { useQuery } from "@tanstack/react-query";
import Link from "next/link";

import { PageHead } from "@/components/page-head";
import { ApiError } from "@/lib/api/client";

import { LoadFailed, Loading } from "../../jobs/_components/load-state";
import { retryServerError } from "../../jobs/_lib/api";
import { isId } from "../../jobs/_lib/ids";
import { fetchAnalysis } from "../_lib/api";
import { useCurrentAnalysis } from "../_lib/use-current-analysis";
import { AnalysisHead } from "./analysis-head";
import { AnalysisResultView } from "./analysis-result";
import styles from "./analysis-result.module.css";

/** 분석 하나를 불러와 결과를 그린다. */
export function AnalysisResultLoader({ id }: { id: string }) {
  const valid = isId(id);
  const analysis = useQuery({
    queryKey: ["analysis", id],
    queryFn: ({ signal }) => fetchAnalysis(id, signal),
    enabled: valid,
    retry: retryServerError,
  });
  const current = useCurrentAnalysis();

  if (analysis.data) {
    return (
      <>
        <AnalysisHead result={analysis.data} />
        {current?.status === "FAILED" && current.postingId === analysis.data.postingId && (
          <p className={`note ${styles.failed}`} role="status">
            마지막 분석을 마치지 못했어요. 아래는 이전에 분석한 결과예요.
          </p>
        )}
        <AnalysisResultView result={analysis.data} />
      </>
    );
  }

  const notFound =
    !valid || (analysis.error instanceof ApiError && analysis.error.status === 404);
  return (
    <>
      <PageHead title="분석 결과" />
      {notFound ? (
        <div className="empty">
          <b>찾는 분석이 없어요</b>
          <Link href="/analyses" className="btn">
            지난 분석 보기
          </Link>
        </div>
      ) : analysis.error ? (
        <LoadFailed error={analysis.error} onRetry={analysis.refetch} />
      ) : (
        <Loading />
      )}
    </>
  );
}
