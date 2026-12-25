// 화면 이동(링크, router.push, 방문 기록)이 시작되는 것을 알린다. instrumentation-client 가 부른다.
const listeners = new Set<() => void>();

export function onNavigationStart(listener: () => void) {
  listeners.add(listener);
  return () => void listeners.delete(listener);
}

/** replace 는 목록이 조건을 주소에 적는 것이라 알리지 않는다. */
export function startNavigation(type: "push" | "replace" | "traverse") {
  if (type !== "replace") {
    listeners.forEach((listener) => listener());
  }
}
