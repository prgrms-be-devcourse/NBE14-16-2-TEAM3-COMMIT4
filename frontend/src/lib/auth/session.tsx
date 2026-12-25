"use client";

import { createContext, type ReactNode, useContext, useMemo, useState } from "react";

/** 로그인한 회원. 로그인 응답(명세 1-3)의 `user`와 같다. */
export type SessionUser = {
  id: number;
  email: string;
  nickname: string;
  careerProfileFilled: boolean;
};

type Session = {
  /** 로그인하지 않았으면 null */
  user: SessionUser | null;
  setUser: (user: SessionUser | null) => void;
};

const SessionContext = createContext<Session | null>(null);

/**
 * 지금 로그인한 회원을 모든 화면에 알려 준다.
 *
 * 로그인과 새로고침 뒤 로그인 되살리기는 CM4-31에서 `setUser`로 잇는다. 그때까지는 늘 로그인 전이다.
 */
export function SessionProvider({
  initialUser = null,
  children,
}: {
  initialUser?: SessionUser | null;
  children: ReactNode;
}) {
  const [user, setUser] = useState(initialUser);
  const session = useMemo(() => ({ user, setUser }), [user]);
  return <SessionContext value={session}>{children}</SessionContext>;
}

export function useSession(): Session {
  const session = useContext(SessionContext);
  if (!session) {
    throw new Error("useSession은 SessionProvider 안에서만 쓸 수 있다");
  }
  return session;
}
