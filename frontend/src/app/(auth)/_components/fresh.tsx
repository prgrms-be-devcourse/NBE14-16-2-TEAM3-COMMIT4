"use client";

import { Fragment, type ReactNode, useLayoutEffect, useReducer } from "react";

/**
 * 화면을 떠나면 안의 내용을 처음 상태로 되돌린다.
 *
 * Next는 떠난 화면을 지우지 않고 숨겨 둔다. 그대로 두면 로그아웃한 뒤 로그인 화면에 왔을 때
 * 앞에서 넣은 비밀번호가 남아 있다.
 */
export function Fresh({ children }: { children: ReactNode }) {
  const [visit, startOver] = useReducer((count: number) => count + 1, 0);
  useLayoutEffect(() => startOver, []);
  return <Fragment key={visit}>{children}</Fragment>;
}
