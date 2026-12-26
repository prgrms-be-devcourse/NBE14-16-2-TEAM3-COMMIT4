"use client";

import { type ReactNode, useId, useLayoutEffect, useReducer, useRef } from "react";

import styles from "./dialog.module.css";
import { ToastAnnouncement } from "./toast";

/**
 * 가운데 창. 창 밖이나 Esc를 누르면 `onClose`를 부른다.
 *
 * `wide`는 마이페이지처럼 내용이 많은 창이다. 안의 배치가 창마다 달라서 제목을 그리지 않고,
 * 화면 낭독기에만 `title`을 알려 준다.
 *
 * `dismissible`을 끄면 Esc와 창 밖을 눌러도 닫히지 않는다. 서버의 답을 기다릴 때 쓴다.
 */
export function Dialog({
  open,
  onClose,
  title,
  tag,
  wide = false,
  dismissible = true,
  describedBy,
  children,
}: {
  open: boolean;
  onClose: () => void;
  title: string;
  /** 제목 위의 작은 표시. 예: "시작하기 1 / 2" */
  tag?: string;
  wide?: boolean;
  dismissible?: boolean;
  /** 창이 열릴 때 화면 낭독기가 제목에 이어 읽을 글의 id */
  describedBy?: string;
  children: ReactNode;
}) {
  const ref = useRef<HTMLDialogElement>(null);
  const pressedOutside = useRef(false);
  const titleId = useId();
  // 브라우저가 스스로 닫은 횟수. 그때 `open`이 그대로면 아래 effect가 다시 연다.
  const [closedByBrowser, countClose] = useReducer((count: number) => count + 1, 0);

  // 다른 화면으로 가면 Next가 이 화면을 지우지 않고 숨긴다. 그때 정리하며 닫지 않으면
  // 보이지 않는 창이 남아 새 화면을 누를 수 없다.
  useLayoutEffect(() => {
    const dialog = ref.current;
    if (!open || !dialog) return;
    dialog.showModal();
    return () => dialog.close();
  }, [open, closedByBrowser]);

  return (
    <dialog
      ref={ref}
      className={wide ? "wide" : undefined}
      aria-label={wide ? title : undefined}
      aria-labelledby={wide ? undefined : titleId}
      aria-describedby={describedBy}
      // 여닫는 것은 `open`이 정한다. 브라우저가 먼저 닫지 않게 막고 알리기만 한다.
      onCancel={(event) => {
        if (event.target !== event.currentTarget) return; // 안의 파일 고르기를 취소한 것
        event.preventDefault();
        if (dismissible) onClose();
      }}
      // 브라우저가 스스로 닫았거나(Esc를 거듭 누름) 화면이 숨겨졌을 때 `open`과 맞춘다.
      // 이 알림은 늦게 오므로 그사이 다시 열렸으면 넘어간다.
      onClose={(event) => {
        if (event.target !== event.currentTarget || !open || event.currentTarget.open) return;
        if (dismissible) onClose();
        countClose();
      }}
      // 창 안에서 글자를 끌어 고르다 밖에서 떼면 닫지 않도록, 누른 곳도 밖이었는지 본다.
      onPointerDown={(event) => {
        pressedOutside.current = event.target === event.currentTarget;
      }}
      onClick={(event) => {
        if (dismissible && pressedOutside.current && event.target === event.currentTarget) {
          onClose();
        }
      }}
    >
      {open && (
        <>
          <div className={`card ${styles.card}`}>
            {tag && <span className={`tag is-match ${styles.tag}`}>{tag}</span>}
            {!wide && <h2 id={titleId}>{title}</h2>}
            {children}
          </div>
          <ToastAnnouncement />
        </>
      )}
    </dialog>
  );
}
