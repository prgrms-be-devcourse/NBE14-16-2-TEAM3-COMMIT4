"use client";

import { type ReactNode, useEffect, useId, useRef } from "react";

/**
 * 가운데 창. 창 밖이나 Esc를 누르면 `onClose`를 부른다.
 *
 * `wide`는 마이페이지처럼 내용이 많은 창이다. 안의 배치가 창마다 달라서 제목을 그리지 않고,
 * 화면 낭독기에만 `title`을 알려 준다.
 */
export function Dialog({
  open,
  onClose,
  title,
  wide = false,
  children,
}: {
  open: boolean;
  onClose: () => void;
  title: string;
  wide?: boolean;
  children: ReactNode;
}) {
  const ref = useRef<HTMLDialogElement>(null);
  const pressedOutside = useRef(false);
  const titleId = useId();

  useEffect(() => {
    const dialog = ref.current;
    if (!dialog) return;
    if (open && !dialog.open) dialog.showModal();
    if (!open && dialog.open) dialog.close();
  }, [open]);

  return (
    <dialog
      ref={ref}
      className={wide ? "wide" : undefined}
      aria-label={wide ? title : undefined}
      aria-labelledby={wide ? undefined : titleId}
      // 여닫는 것은 `open`이 정한다. 브라우저가 먼저 닫지 않게 막고 알리기만 한다.
      onCancel={(event) => {
        if (event.target !== event.currentTarget) return; // 안의 파일 고르기를 취소한 것
        event.preventDefault();
        onClose();
      }}
      // 브라우저가 스스로 닫았을 때(Esc를 거듭 누름) `open`과 어긋나지 않게 맞춘다.
      onClose={(event) => {
        if (open && event.target === event.currentTarget) onClose();
      }}
      // 창 안에서 글자를 끌어 고르다 밖에서 떼면 닫지 않도록, 누른 곳도 밖이었는지 본다.
      onPointerDown={(event) => {
        pressedOutside.current = event.target === event.currentTarget;
      }}
      onClick={(event) => {
        if (pressedOutside.current && event.target === event.currentTarget) onClose();
      }}
    >
      {open && (
        <div className="card">
          {!wide && <h2 id={titleId}>{title}</h2>}
          {children}
        </div>
      )}
    </dialog>
  );
}
