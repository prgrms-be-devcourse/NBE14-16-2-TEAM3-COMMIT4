// `src/assets/icons` 의 SVG 를 옮겨 둔 것. 색을 글자색에서 받으려면 본문에 넣어야 한다.
function Icon({ children }: { children: React.ReactNode }) {
  return (
    <svg className="icon" viewBox="0 0 24 24" aria-hidden="true">
      {children}
    </svg>
  );
}

export function BookmarkIcon() {
  return (
    <Icon>
      <path d="M7 4h10v16l-5-4-5 4z" />
    </Icon>
  );
}

/** 로그인해야 쓰는 버튼에 붙이는 자물쇠 */
export function Lock() {
  return (
    <span className="lock" title="로그인이 필요해요">
      <Icon>
        <rect x="5.5" y="10.5" width="13" height="9.5" rx="2" />
        <path d="M8.5 10.5V8a3.5 3.5 0 0 1 7 0v2.5" />
      </Icon>
    </span>
  );
}
