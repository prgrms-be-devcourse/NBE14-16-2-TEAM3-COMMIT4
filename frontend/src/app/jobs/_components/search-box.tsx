"use client";

import { useEffect, useEffectEvent, useRef, useState } from "react";

import { onNavigationStart } from "@/lib/navigation-start";

/** 치기를 멈춘 뒤 부르기까지 기다리는 시간 */
export const WAIT_MS = 300;

/** 검색창. 치기를 잠깐 멈추면 검색어를 넘긴다. */
export function SearchBox({
  value,
  onSearch,
}: {
  value: string;
  onSearch: (value: string) => void;
}) {
  const [text, setText] = useState(value);
  const [applied, setApplied] = useState(value);

  // 뒤로 가기처럼 주소의 검색어가 밖에서 바뀌면 입력칸도 따라간다.
  if (applied !== value) {
    setApplied(value);
    if (text.trim() !== value) {
      setText(value);
    }
  }

  // 주소가 다시 그려질 때마다 기다림이 처음부터 시작되지 않게 함수는 의존성에서 뺀다.
  const apply = useEffectEvent(onSearch);

  const timer = useRef<ReturnType<typeof setTimeout>>(undefined);

  // 다른 화면이나 방문 기록으로 옮기면 아직 보내지 않은 글자는 버린다. 옮겨 가는 중에 보내면 이동이 취소되고,
  // 숨은 화면에 남겨 두면 돌아왔을 때 보낸다. Next 는 이동의 transition 안에서 알려 주어 상태 갱신은 도착해야
  // 반영되므로, 타이머는 바로 지운다.
  const discard = useEffectEvent(() => {
    clearTimeout(timer.current);
    // 버릴 것이 있을 때만 바꾼다. 옛 값을 넣어 두면, 옮긴 주소의 검색어를 뒤늦게 덮을 수 있다.
    if (text.trim() !== applied) {
      setText(applied);
    }
  });
  useEffect(() => onNavigationStart(() => discard()), []);

  useEffect(() => {
    if (text.trim() === applied) {
      return;
    }
    timer.current = setTimeout(() => apply(text.trim()), WAIT_MS);
    return () => clearTimeout(timer.current);
  }, [text, applied]);

  return (
    <>
      <input
        type="search"
        aria-label="공고 검색"
        placeholder="회사, 공고 제목으로 검색"
        maxLength={100}
        value={text}
        onChange={(event) => setText(event.target.value)}
      />
      {text.trim().length === 1 && <p className="hint">두 글자부터 찾아요</p>}
    </>
  );
}
