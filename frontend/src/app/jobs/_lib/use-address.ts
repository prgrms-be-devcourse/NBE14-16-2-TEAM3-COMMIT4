"use client";

import { useRouter, useSearchParams } from "next/navigation";
import { useEffect, useState } from "react";
import { flushSync } from "react-dom";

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

  // 방문 기록을 오가거나, 링크를 누르거나, 화면을 떠나면 라우터는 기다리던 것을 버리므로 여기서도 버린다.
  // 중간 주소를 건너뛰어 도착하지 않았거나, 옮긴 주소가 처음과 같으면 주소만 보고는 알 수 없다.
  useEffect(() => {
    const forget = () =>
      setState((state) => (state.sent.length ? { seen: state.seen, sent: [] } : state));
    // 새 탭, 새 창으로 여는 누르기는 이 화면의 주소를 바꾸지 않는다.
    const forgetOnLink = (event: MouseEvent) => {
      const link = (event.target as Element).closest("a[href]");
      const elsewhere =
        event.button !== 0 || event.metaKey || event.ctrlKey || event.shiftKey || event.altKey;
      if (link && !elsewhere && link.getAttribute("target") !== "_blank") {
        forget();
      }
    };
    window.addEventListener("popstate", forget);
    // 링크가 할 일을 마친 뒤에 듣는다. 먼저 다시 그리면 누른 줄이 사라질 수 있다.
    window.addEventListener("click", forgetOnLink);
    return () => {
      window.removeEventListener("popstate", forget);
      window.removeEventListener("click", forgetOnLink);
      // 다른 화면으로 옮기면 이 화면은 숨은 채 남는다(cacheComponents). 숨을 때도 이 정리가 돈다.
      forget();
    };
  }, []);

  if (state.seen !== address) {
    // 보낸 적 없는 주소는 뒤로 가기처럼 밖에서 바뀐 것이라 기다리던 것을 버린다.
    const arrived = state.sent.indexOf(address);
    setState({ seen: address, sent: arrived < 0 ? [] : state.sent.slice(arrived + 1) });
  }

  const current = state.sent.at(-1) ?? address;

  /** 바꿀 때마다 방문 기록을 늘리지 않는다. */
  function change(edit: (params: URLSearchParams) => void) {
    const params = new URLSearchParams(current);
    edit(params);
    const next = params.toString();
    if (next === new URLSearchParams(current).toString()) {
      return;
    }
    // 곧바로 다시 그린다. 그려지기 전에 더 치거나 누르면, 화면이 보내기 전의 값으로 움직인다.
    flushSync(() => setState(({ seen, sent }) => ({ seen, sent: [...sent, next] })));
    router.replace(next ? `/jobs?${next}` : "/jobs", { scroll: false });
  }

  return [current, change] as const;
}
