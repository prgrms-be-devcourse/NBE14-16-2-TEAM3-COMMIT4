"use client";

import { usePathname } from "next/navigation";
import { useLayoutEffect, useRef } from "react";

/** 가장 늦은 움직임(막대가 차는 것)이 끝나는 때 */
const MOTION_MS = 1200;

/**
 * 화면을 옮기면 본문이 아래에서 올라오며 나타나게 한다(`main.is-entering`).
 *
 * 처음 들어왔을 때는 이미 보이는 화면이 다시 움직이므로 붙이지 않는다. 끝나면 떼어서
 * '더 보기'처럼 나중에 더해지는 줄이 늦게 나타나지 않게 한다.
 */
export function EnterMotion() {
  const pathname = usePathname();
  const last = useRef(pathname);

  useLayoutEffect(() => {
    if (last.current === pathname) return;
    last.current = pathname;
    // 떠난 화면은 지워지지 않고 숨겨져 있으므로 보이는 것을 고른다.
    const main = Array.from(document.querySelectorAll("main")).find(
      (element) => element.checkVisibility?.() ?? true,
    );
    if (!main) return;
    main.classList.add("is-entering");
    const timer = setTimeout(() => main.classList.remove("is-entering"), MOTION_MS);
    return () => clearTimeout(timer);
  }, [pathname]);

  return null;
}
