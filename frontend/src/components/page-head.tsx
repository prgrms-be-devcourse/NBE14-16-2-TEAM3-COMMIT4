import type { ReactNode } from "react";

/** 화면 머리: 큰 제목, 한 줄 설명, 오른쪽 주요 버튼(`children`). 모든 화면은 이것으로 시작한다. */
export function PageHead({
  title,
  description,
  children,
}: {
  title: string;
  description?: ReactNode;
  children?: ReactNode;
}) {
  return (
    <div className="page-head">
      <div>
        <h1>{title}</h1>
        {description && <p className="text-sub">{description}</p>}
      </div>
      {children && <div className="row wrap">{children}</div>}
    </div>
  );
}
