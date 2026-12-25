import { useQuery } from "@tanstack/react-query";

import { fetchCurrentAnalysis } from "./api";

/**
 * 마지막 분석의 상태. 실패를 알리는 데만 쓰므로 못 읽으면 없는 것으로 본다.
 * 진행 중인 분석을 지켜보는 일은 분석 창(CM4-81)이 한다.
 */
export function useCurrentAnalysis() {
  const { data, isError } = useQuery({
    queryKey: ["analysis-current"],
    queryFn: ({ signal }) => fetchCurrentAnalysis(signal),
    retry: false,
    staleTime: 0,
  });
  // 다시 읽기가 실패해도 앞의 응답이 남아 있어서, 지난 실패를 계속 알리지 않게 버린다.
  return isError ? null : data;
}
