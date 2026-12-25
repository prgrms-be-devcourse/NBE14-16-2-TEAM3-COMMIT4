"use client";

import type { ReactNode } from "react";

import { useSession } from "@/lib/auth/session";
import { useGoToLogin } from "@/lib/auth/use-go-to-login";

import { EmptyState } from "./empty-state";
import styles from "./login-gate.module.css";
import { LoginLock, useRequireLogin } from "./login-prompt";
import { PageHead } from "./page-head";

/**
 * 내 데이터가 필요한 화면을 감싼다. 로그인하면 `children`을, 로그인 전에는 화면의 틀과 로그인 안내를 보여 준다.
 *
 * `children`은 클라이언트 컴포넌트로 만든다. 서버 컴포넌트를 넣으면 로그인 전에도 실행되고 내용이 전송된다.
 */
export function LoginGate({
  title,
  description,
  ability,
  sections,
  action,
  children,
}: {
  title: string;
  description: string;
  /** 로그인하면 이 화면에서 할 수 있는 일 한 줄 */
  ability: string;
  /** 흐리게 보여 줄 칸의 이름 */
  sections: string[];
  /** 화면 머리 오른쪽의 주요 버튼 글. 없는 화면은 비운다. */
  action?: string;
  children: ReactNode;
}) {
  const { status } = useSession();
  const goToLogin = useGoToLogin();
  const requireLogin = useRequireLogin();

  if (status === "user") {
    return children;
  }
  if (status === "loading") {
    return <PageHead title={title} description={description} />;
  }

  return (
    <>
      <PageHead title={title} description={description}>
        {action && (
          <button type="button" className="btn primary" onClick={() => requireLogin(() => {})}>
            {action}
            <LoginLock />
          </button>
        )}
      </PageHead>
      <div className="card">
        <EmptyState title="로그인이 필요한 기능이에요" description={ability}>
          <button type="button" className="btn sm primary" onClick={() => goToLogin("/login")}>
            로그인
          </button>
          <button type="button" className="btn sm" onClick={() => goToLogin("/signup")}>
            회원가입
          </button>
        </EmptyState>
      </div>
      <div className={`grid grid-2 ${styles.sections}`}>
        {sections.map((section) => (
          <div key={section} className="card frame">
            <h2>{section}</h2>
            <p className="text-sub">로그인하면 여기에 나와요.</p>
          </div>
        ))}
      </div>
    </>
  );
}
