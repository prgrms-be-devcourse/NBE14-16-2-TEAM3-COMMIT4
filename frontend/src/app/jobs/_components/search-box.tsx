"use client";

import { useEffect, useEffectEvent, useState } from "react";

import { useLinkLeave } from "../_lib/use-link-leave";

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

  // 아직 보내지 않은 검색어는 버린다. 옮겨 가는 중에 보내면 라우터가 이동을 그만두고 목록으로 돌아온다.
  useLinkLeave(() => setText(applied));

  useEffect(() => {
    if (text.trim() === applied) {
      return;
    }
    const timer = setTimeout(() => apply(text.trim()), WAIT_MS);
    return () => clearTimeout(timer);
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
