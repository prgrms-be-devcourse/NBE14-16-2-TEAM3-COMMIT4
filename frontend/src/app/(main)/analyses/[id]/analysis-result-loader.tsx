"use client";

import { useQuery } from "@tanstack/react-query";

import { LoadFailed, Loading } from "../../jobs/_components/load-state";
import { retryServerError } from "../../jobs/_lib/api";
import { fetchAnalysis } from "../_lib/api";
import { AnalysisHead } from "./analysis-head";
import { AnalysisResultView } from "./analysis-result";

/** 분석 하나를 불러와 결과를 그린다. */
export function AnalysisResultLoader({ id }: { id: string }) {
  const analysis = useQuery({
    queryKey: ["analysis", id],
    queryFn: ({ signal }) => fetchAnalysis(id, signal),
    retry: retryServerError,
  });

  if (analysis.data) {
    return (
      <>
        <AnalysisHead result={analysis.data} />
        <AnalysisResultView result={analysis.data} />
      </>
    );
  }
  if (analysis.error) {
    return <LoadFailed error={analysis.error} onRetry={analysis.refetch} />;
  }
  return <Loading />;
}
