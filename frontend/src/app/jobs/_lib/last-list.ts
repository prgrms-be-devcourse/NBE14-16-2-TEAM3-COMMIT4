import { useSyncExternalStore } from "react";

// 마지막으로 본 목록의 조건. 상세의 '목록'이 여기로 간다. 새로 고치면 잊는다.
let last = "";

export function rememberList(address: string) {
  last = address;
}

const subscribe = () => () => {};

export function useListHref() {
  return useSyncExternalStore(
    subscribe,
    () => (last ? `/jobs?${last}` : "/jobs"),
    () => "/jobs",
  );
}
