"use client";

import { createContext, type ReactNode, useContext, useMemo, useState } from "react";

import type { Theme } from "@/lib/theme";

/** 로그인한 회원. 로그인 응답(명세 1-3)의 `user`와 같다. */
export type SessionUser = {
  id: number;
  email: string;
  nickname: string;
  careerProfileFilled: boolean;
  /** 계정에 저장된 화면 설정. 로그인 응답에는 없고, 새로고침해 되살렸을 때만 있다. */
  theme?: Theme;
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
  /** 닉네임이 바뀐 것을 알린다. 그사이 로그아웃했거나 다른 회원이면 넘어간다. */
  updateUser: (user: Pick<SessionUser, "id" | "nickname">) => void;
};

const SessionContext = createContext<Session | null>(null);

/**
 * 지금 로그인한 회원을 모든 화면에 알려 준다.
 *
 * 로그인하고 되살리는 일은 `token.ts`와 `SessionKeeper`가 하고 `setUser`로 알려 준다.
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
      updateUser: ({ id, nickname }) =>
        setUser((current) => (current?.id === id ? { ...current, nickname } : current)),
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
