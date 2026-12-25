"use client";

import { type ReactNode, useId } from "react";

import { Dialog } from "./dialog";
import styles from "./dialog.module.css";

/**
 * 되돌릴 수 없는 일을 하기 전에 한 번 더 묻는 창. `description`에 무엇이 함께 지워지는지 적는다.
 *
 * 실행 버튼을 눌러도 창은 저절로 닫히지 않는다. 서버가 답하면 부르는 쪽에서 `open`을 끈다.
 * 이미 보낸 요청은 취소할 수 없으므로 `pending` 동안에는 닫히지 않는다.
 */
export function ConfirmDialog({
  open,
  onClose,
  title,
  description,
  confirmLabel,
  onConfirm,
  tone = "danger",
  pending = false,
}: {
  open: boolean;
  onClose: () => void;
  title: string;
  description: ReactNode;
  /** 실행 버튼의 글. 예: "삭제" */
  confirmLabel: string;
  onConfirm: () => void;
  /** 지우는 일이 아니면 "primary" */
  tone?: "danger" | "primary";
  /** 서버의 답을 기다리는 동안 두 버튼과 창 닫기를 막는다. */
  pending?: boolean;
}) {
  const descriptionId = useId();
  // `disabled`로 막으면 누른 버튼이 키보드 위치를 잃는다.
  const waiting = pending ? styles.waiting : "";

  return (
    <Dialog
      open={open}
      onClose={onClose}
      title={title}
      dismissible={!pending}
      describedBy={descriptionId}
    >
      <p id={descriptionId} className={`text-sub ${styles.description}`}>
        {description}
      </p>
      <div className={`row ${styles.actions}`}>
        <button
          type="button"
          className={`btn ${waiting}`}
          aria-disabled={pending}
          onClick={() => !pending && onClose()}
        >
          취소
        </button>
        <button
          type="button"
          className={`btn ${tone} ${waiting}`}
          aria-disabled={pending}
          onClick={() => !pending && onConfirm()}
        >
          {confirmLabel}
        </button>
      </div>
    </Dialog>
  );
}
