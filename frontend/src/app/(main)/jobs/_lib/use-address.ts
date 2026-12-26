"use client";

import { useRouter, useSearchParams } from "next/navigation";
import { startTransition, useEffect, useOptimistic } from "react";

import { rememberList } from "./last-list";

/**
 * 목록의 조건을 둔 주소를 읽고 바꾼다.
 *
 * `router.replace` 는 늦게 반영되므로, 그동안은 보낸 값을 보여 준다. 이동이 끝나면 React 가 보낸 값을 버리고
 * 실제 주소를 따른다. 다른 화면이나 방문 기록으로 옮겨 보낸 것이 취소돼도 마찬가지다.
 */
export function useAddress() {
  const router = useRouter();
  const arrived = useSearchParams().toString();
  const [address, setSent] = useOptimistic(arrived);

  // 상세의 '목록'이 갈 곳은 실제로 바뀐 주소만 기억한다. 보낸 값은 취소될 수 있다.
  useEffect(() => rememberList(arrived), [arrived]);

  /** 바꿀 때마다 방문 기록을 늘리지 않는다. */
  function change(edit: (params: URLSearchParams) => void) {
    const params = new URLSearchParams(address);
    edit(params);
    const next = params.toString();
    if (next === new URLSearchParams(address).toString()) {
      return;
    }
    startTransition(() => {
      setSent(next);
      router.replace(next ? `/jobs?${next}` : "/jobs", { scroll: false });
    });
  }

  return [address, change] as const;
}
