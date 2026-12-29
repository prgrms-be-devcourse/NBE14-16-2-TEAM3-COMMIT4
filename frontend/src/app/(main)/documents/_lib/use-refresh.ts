import { useQueryClient } from "@tanstack/react-query";

/** 문서가 바뀐 뒤에 부른다. 목록, 용량, 베이스와 열어 둔 문서 상세, 검토 상태, 홈을 새로 받는다. */
export function useRefresh() {
  const queryClient = useQueryClient();
  return async ({ detail = true, base = false } = {}) => {
    // 지운 문서의 상세는 다시 부르지 않는다. 목록으로 가기 전에 "없는 문서"가 보인다.
    const keys = [["documents"], ["home"], ...(detail ? [["document"], ["document-review"]] : [])];
    // 베이스가 바뀌면 서버가 추천을 다시 계산한다.
    if (base) keys.push(["postings"], ["posting"]);
    // 처음 받는 중이면 `invalidateQueries`가 그 요청의 답을 그대로 쓰므로 먼저 취소한다.
    await Promise.all(keys.map((queryKey) => queryClient.cancelQueries({ queryKey })));
    await Promise.all(keys.map((queryKey) => queryClient.invalidateQueries({ queryKey })));
  };
}
