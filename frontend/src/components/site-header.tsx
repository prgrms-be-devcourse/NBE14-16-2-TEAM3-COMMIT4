"use client";

import Link from "next/link";
import { usePathname } from "next/navigation";
import { Suspense } from "react";

import { useSession } from "@/lib/auth/session";
import { toggleTheme } from "@/lib/theme";

import { BellIcon, ThemeIcon } from "./icons";
import styles from "./site-header.module.css";

const MENU = [
  { href: "/", label: "홈" },
  { href: "/jobs", label: "공고" },
  { href: "/applications", label: "지원 현황" },
  { href: "/calendar", label: "일정" },
  { href: "/documents", label: "내 문서" },
  { href: "/analyses", label: "AI 분석" },
];

/** 모든 화면 위쪽에 붙는 메뉴. 로그인 전에는 알림 종과 프로필 자리에 로그인, 회원가입을 둔다. */
export function SiteHeader() {
  const { user } = useSession();

  return (
    <header className="topbar">
      <div className="topbar-inner">
        <Link href={user ? "/" : "/jobs"} className="logo">
          <i aria-hidden="true">최</i>최최종
        </Link>
        {/* `/jobs/[id]`처럼 요청이 와야 정해지는 주소에서는 강조 없는 메뉴를 먼저 보여 준다. */}
        <Suspense fallback={<Menu pathname={null} />}>
          <CurrentMenu />
        </Suspense>
        <span className="grow" />
        {user && (
          // 안 읽은 개수(count-badge)는 알림 화면(CM4-33)에서 붙인다.
          <Link href="/notifications" className="icon-btn" aria-label="알림">
            <BellIcon />
          </Link>
        )}
        <button
          type="button"
          className="icon-btn"
          aria-label="밝은·어두운 화면 바꾸기"
          onClick={toggleTheme}
        >
          <ThemeIcon />
        </button>
        {user ? (
          // 마이페이지 창은 CM4-32에서 잇는다.
          <button type="button" className="profile-btn" aria-label="마이페이지 열기">
            <span className={`avatar ${styles.avatar}`} aria-hidden="true">
              {Array.from(user.nickname)[0]}
            </span>
            <b>{user.nickname}</b>
          </button>
        ) : (
          <>
            <Link href="/login" className="btn sm">
              로그인
            </Link>
            <Link href="/signup" className="btn sm primary">
              회원가입
            </Link>
          </>
        )}
      </div>
    </header>
  );
}

function CurrentMenu() {
  return <Menu pathname={usePathname()} />;
}

function Menu({ pathname }: { pathname: string | null }) {
  return (
    <nav aria-label="주 메뉴">
      {MENU.map(({ href, label }) => {
        // `/jobs/7`에서도 '공고'를 강조한다.
        const on = pathname === href || (href !== "/" && pathname?.startsWith(`${href}/`));
        return (
          <Link
            key={href}
            href={href}
            className={`nav-item ${on ? "is-on" : ""}`}
            aria-current={on ? "page" : undefined}
          >
            {label}
          </Link>
        );
      })}
    </nav>
  );
}
