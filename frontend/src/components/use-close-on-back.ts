import { useEffect, useEffectEvent } from "react";

/** 여러 화면이 함께 쓰는 창은 뒤로 가도 남는다. 앞 화면에 뜬 채로 있지 않게 닫는다. */
export function useCloseOnBack(open: boolean, close: () => void) {
  const onBack = useEffectEvent(close);
  useEffect(() => {
    if (!open) return;
    const listener = () => onBack();
    window.addEventListener("popstate", listener);
    return () => window.removeEventListener("popstate", listener);
  }, [open]);
}
