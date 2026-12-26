import { useEffect, useState } from "react";

const secondsLeft = (expiresAt: number) => Math.max(0, Math.ceil((expiresAt - Date.now()) / 1000));

/** 코드를 쓸 수 있는 남은 시간. 시각이 바뀌면 `key`로 새로 그린다. */
export function TimeLeft({ expiresAt }: { expiresAt: number }) {
  const [left, setLeft] = useState(() => secondsLeft(expiresAt));
  useEffect(() => {
    const timer = setInterval(() => setLeft(secondsLeft(expiresAt)), 1000);
    return () => clearInterval(timer);
  }, [expiresAt]);

  if (expiresAt === 0) return <>새 코드를 받아 주세요</>;
  if (left === 0) return <>시간이 지났어요</>;
  return (
    <>
      남은 시간 {Math.floor(left / 60)}:{String(left % 60).padStart(2, "0")}
    </>
  );
}
