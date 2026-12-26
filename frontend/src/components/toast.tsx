"use client";

import {
  createContext,
  type ReactNode,
  useCallback,
  useContext,
  useEffect,
  useRef,
  useState,
} from "react";

import styles from "./toast.module.css";

const VISIBLE_MS = 2600;

const ToastContext = createContext<((message: string) => void) | null>(null);
const VisibleToastContext = createContext("");

/** 짧은 알림 글을 한 번만 그려 두고 `useToast`로 띄운다. */
export function ToastProvider({ children }: { children: ReactNode }) {
  const ref = useRef<HTMLDivElement>(null);
  const timer = useRef<ReturnType<typeof setTimeout>>(undefined);
  const [message, setMessage] = useState("");
  const [visible, setVisible] = useState(false);

  const show = useCallback((next: string) => {
    // 창(<dialog>)은 z-index와 상관없이 맨 위에 그려진다. 다시 열어야 나중에 연 창보다 위에 온다.
    ref.current?.hidePopover?.();
    ref.current?.showPopover?.();
    setMessage(next);
    setVisible(true);
    clearTimeout(timer.current);
    timer.current = setTimeout(() => setVisible(false), VISIBLE_MS);
  }, []);

  useEffect(() => () => clearTimeout(timer.current), []);

  return (
    <ToastContext value={show}>
      <VisibleToastContext value={visible ? message : ""}>
        {children}
        <ToastAnnouncement />
      </VisibleToastContext>
      {/* 서서히 사라지는 동안 글이 남아 있어야 해서, 화면 낭독기가 읽는 곳을 따로 둔다. */}
      <div
        ref={ref}
        popover="manual"
        aria-hidden="true"
        className={`toast ${styles.layer} ${visible ? "is-on" : ""}`}
      >
        {message}
      </div>
    </ToastContext>
  );
}

/**
 * 화면 낭독기에 알림 글을 읽어 준다. 알림이 사라지면 비운다.
 *
 * 창이 떠 있으면 화면 낭독기는 창 밖을 읽지 못하므로 `Dialog` 안에도 하나 둔다.
 */
export function ToastAnnouncement() {
  return (
    <div role="status" className={styles.announce}>
      {useContext(VisibleToastContext)}
    </div>
  );
}

/** 저장, 삭제, 오류 같은 결과를 화면 아래에 잠깐 알린다. 예: `toast("저장했어요")` */
export function useToast() {
  const show = useContext(ToastContext);
  if (!show) {
    throw new Error("useToast는 ToastProvider 안에서만 쓸 수 있다");
  }
  return show;
}
