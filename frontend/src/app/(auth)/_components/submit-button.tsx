import type { ReactNode } from "react";

import styles from "../auth.module.css";

/**
 * 양식을 보내는 버튼. 기다리는 동안(`busy`) 흐리게 한다.
 *
 * `disabled`로 막으면 키보드 위치를 잃으므로, 두 번 보내지 않는 것은 `useSubmit`이 막는다.
 */
export function SubmitButton({
  busy,
  disabled,
  children,
}: {
  busy: boolean;
  disabled?: boolean;
  children: ReactNode;
}) {
  return (
    <button
      className={`btn primary ${busy ? styles.waiting : ""}`}
      disabled={disabled}
      aria-disabled={busy}
    >
      {children}
    </button>
  );
}
