"use client";

import { useRouter, useSearchParams } from "next/navigation";
import { useEffect, useLayoutEffect, useRef, useState } from "react";

/**
 * 목록의 조건을 둔 주소를 읽고 바꾼다.
 *
 * `router.replace` 는 늦게 반영되므로, 보냈지만 아직 도착하지 않은 주소를 기억해 화면은 마지막으로 보낸 값을 따른다.
 * 그래서 이어서 바꾼 조건이 합쳐지고, 내가 보낸 주소가 늦게 도착해도 되돌아가지 않는다.
 */
export function useAddress() {
  const router = useRouter();
  const address = useSearchParams().toString();
  const [state, setState] = useState({ seen: address, sent: [] as string[] });

  // 방문 기록을 오가면 기다리던 것은 버린다. 라우터가 중간 주소를 건너뛰면 도착하지 않은 것이 남기 때문이다.
  useEffect(() => {
    const forget = () => setState(({ seen }) => ({ seen, sent: [] }));
    window.addEventListener("popstate", forget);
    return () => window.removeEventListener("popstate", forget);
  }, []);

  if (state.seen !== address) {
    // 보낸 적 없는 주소는 뒤로 가기처럼 밖에서 바뀐 것이라 기다리던 것을 버린다.
    const arrived = state.sent.indexOf(address);
    setState({ seen: address, sent: arrived < 0 ? [] : state.sent.slice(arrived + 1) });
  }

  const current = state.sent.at(-1) ?? address;

  // 보낸 뒤 화면이 다시 그려지기 전에 또 바꿀 수 있어, 마지막으로 보낸 값은 바로 읽히는 곳에도 둔다.
  const latest = useRef(current);
  useLayoutEffect(() => {
    latest.current = current;
  }, [current]);

  /** 바꿀 때마다 방문 기록을 늘리지 않는다. */
  function change(edit: (params: URLSearchParams) => void) {
    const params = new URLSearchParams(latest.current);
    edit(params);
    const next = params.toString();
    if (next === new URLSearchParams(latest.current).toString()) {
      return;
    }
    latest.current = next;
    setState(({ seen, sent }) => ({ seen, sent: [...sent, next] }));
    router.replace(next ? `/jobs?${next}` : "/jobs", { scroll: false });
  }

  return [current, change] as const;
}
