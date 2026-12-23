import Link from "next/link";

/** 모든 화면 위쪽에 붙는 공통 머리글. */
export function SiteHeader() {
  return (
    <header className="topbar">
      <div className="topbar-inner">
        <Link href="/" className="logo">
          <i aria-hidden="true">핏</i>서류핏
        </Link>
      </div>
    </header>
  );
}
