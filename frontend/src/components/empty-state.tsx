import type { ReactNode } from "react";

import styles from "./empty-state.module.css";

/** 빈 화면 안내: 한 줄 제목, 한 줄 설명, 바로 가는 버튼(`children`). */
export function EmptyState({
  title,
  description,
  children,
}: {
  title: string;
  description?: ReactNode;
  children?: ReactNode;
}) {
  return (
    <div className="empty">
      <b>{title}</b>
      {description}
      {children && <div className={`row wrap ${styles.actions}`}>{children}</div>}
    </div>
  );
}
