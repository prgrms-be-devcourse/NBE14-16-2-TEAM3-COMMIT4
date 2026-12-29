import type { ReactNode } from "react";

// `src/assets/icons`의 SVG를 옮겨 둔 것. 색을 글자색에서 받으려면 본문에 넣어야 한다.
function Icon({ children }: { children: ReactNode }) {
  return (
    <svg className="icon" viewBox="0 0 24 24" aria-hidden="true">
      {children}
    </svg>
  );
}

export function BellIcon() {
  return (
    <Icon>
      <path d="M6 9.5a6 6 0 0 1 12 0c0 5.5 2 6.5 2 7.5H4c0-1 2-2 2-7.5M10 20.2h4" />
    </Icon>
  );
}

export function PersonIcon() {
  return (
    <Icon>
      <circle cx="12" cy="8" r="4" />
      <path d="M4 21c1-4.5 4-6 8-6s7 1.5 8 6" />
    </Icon>
  );
}

export function BriefcaseIcon() {
  return (
    <Icon>
      <path d="M4 8h16v11H4zM9 8V5h6v3M4 13h16" />
    </Icon>
  );
}

export function LogoutIcon() {
  return (
    <Icon>
      <path d="M10 4H5v16h5M15 8l4 4-4 4M9 12h10" />
    </Icon>
  );
}

export function ThemeIcon() {
  return (
    <Icon>
      <circle cx="12" cy="12" r="4" />
      <path d="M12 2.5v2M12 19.5v2M2.5 12h2M19.5 12h2M5.3 5.3l1.4 1.4M17.3 17.3l1.4 1.4M5.3 18.7l1.4-1.4M17.3 6.7l1.4-1.4" />
    </Icon>
  );
}

/** 자물쇠. 따로 정하지 않으면 로그인해야 쓰는 버튼에 붙이는 것이다. */
export function Lock({ title = "로그인이 필요해요" }: { title?: string }) {
  return (
    <span className="lock" title={title}>
      <Icon>
        <rect x="5.5" y="10.5" width="13" height="9.5" rx="2" />
        <path d="M8.5 10.5V8a3.5 3.5 0 0 1 7 0v2.5" />
      </Icon>
    </span>
  );
}
