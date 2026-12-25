import { useQuery } from "@tanstack/react-query";

import { fetchCurrentAnalysis } from "./api";

/**
 * 마지막 분석의 상태. 실패를 알리는 데만 쓰므로 못 읽으면 없는 것으로 본다.
 * 진행 중인 분석을 지켜보는 일은 분석 창(CM4-81)이 한다.
 */
export function useCurrentAnalysis() {
  return useQuery({
    queryKey: ["analysis-current"],
    queryFn: ({ signal }) => fetchCurrentAnalysis(signal),
    retry: false,
    staleTime: 0,
  }).data;
}
