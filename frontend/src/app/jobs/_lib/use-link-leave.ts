import { useEffect, useEffectEvent } from "react";

/**
 * 같은 창에서 옮기는 링크를 누르면 `onLeave` 를 부른다. 새 탭, 새 창으로 여는 누르기는 이 화면을 옮기지 않는다.
 */
export function useLinkLeave(onLeave: () => void) {
  const leave = useEffectEvent(onLeave);

  useEffect(() => {
    const listen = (event: MouseEvent) => {
      const link = (event.target as Element).closest("a[href]");
      const elsewhere =
        event.button !== 0 || event.metaKey || event.ctrlKey || event.shiftKey || event.altKey;
      if (link && !elsewhere && link.getAttribute("target") !== "_blank") {
        leave();
      }
    };
    // 링크가 할 일을 마친 뒤에 듣는다. 먼저 다시 그리면 누른 줄이 사라질 수 있다.
    window.addEventListener("click", listen);
    return () => window.removeEventListener("click", listen);
  }, []);
}
