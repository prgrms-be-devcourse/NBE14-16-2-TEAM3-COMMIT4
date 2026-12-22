import Link from "next/link";

/** 모든 화면 위쪽에 붙는 공통 머리글. */
export function SiteHeader() {
  return (
    <header className="border-b border-zinc-200">
      <div className="mx-auto flex h-14 w-full max-w-5xl items-center px-4">
        <Link href="/" className="text-lg font-semibold">
          서류핏
        </Link>
      </div>
    </header>
  );
}
