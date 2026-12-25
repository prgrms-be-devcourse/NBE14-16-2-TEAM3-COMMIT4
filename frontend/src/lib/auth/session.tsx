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
  /**
   * `loading`은 새로고침 뒤 로그인을 되살리는 중이라 아직 모른다는 뜻이다.
   * `user`가 null인 것만 보고 로그인 안내를 띄우면 로그인한 사람에게도 잠깐 보인다.
   */
  status: "loading" | "guest" | "user";
  /** 로그인하지 않았거나 아직 모르면 null */
  user: SessionUser | null;
  /** 로그인하면 회원을, 로그아웃했거나 되살리지 못했으면 null을 넣는다. */
  setUser: (user: SessionUser | null) => void;
};

const SessionContext = createContext<Session | null>(null);

/**
 * 지금 로그인한 회원을 모든 화면에 알려 준다.
 *
 * 로그인과 새로고침 뒤 로그인 되살리기는 CM4-31에서 `restoring`과 `setUser`로 잇는다. 그때까지는 늘 로그인 전이다.
 */
export function SessionProvider({
  initialUser = null,
  restoring = false,
  children,
}: {
  initialUser?: SessionUser | null;
  /** 켜면 `setUser`를 처음 부를 때까지 `loading`이다. */
  restoring?: boolean;
  children: ReactNode;
}) {
  // undefined는 아직 모른다는 뜻이다.
  const [user, setUser] = useState(restoring ? undefined : initialUser);
  const session = useMemo<Session>(
    () => ({
      status: user === undefined ? "loading" : user ? "user" : "guest",
      user: user ?? null,
      setUser,
    }),
    [user],
  );
  return <SessionContext value={session}>{children}</SessionContext>;
}

export function useSession(): Session {
  const session = useContext(SessionContext);
  if (!session) {
    throw new Error("useSession은 SessionProvider 안에서만 쓸 수 있다");
  }
  return session;
}
