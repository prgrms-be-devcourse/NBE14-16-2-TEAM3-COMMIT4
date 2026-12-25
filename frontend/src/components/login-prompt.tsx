"use client";

import { createContext, type ReactNode, useCallback, useContext, useEffect, useState } from "react";

import { useSession } from "@/lib/auth/session";
import { useGoToLogin } from "@/lib/auth/use-go-to-login";

import { Dialog } from "./dialog";
import styles from "./dialog.module.css";
import { Lock } from "./icons";

const LoginPromptContext = createContext<(() => void) | null>(null);

/** 로그인 안내 창을 한 번만 그려 두고 `useRequireLogin`으로 연다. */
export function LoginPromptProvider({ children }: { children: ReactNode }) {
  const [open, setOpen] = useState(false);
  const goToLogin = useGoToLogin();
  const show = useCallback(() => setOpen(true), []);
  const close = () => setOpen(false);

  // 이 창은 모든 화면이 함께 쓰므로 뒤로 가도 남는다. 앞 화면에 뜬 채로 있지 않게 닫는다.
  useEffect(() => {
    if (!open) return;
    const closeOnBack = () => setOpen(false);
    window.addEventListener("popstate", closeOnBack);
    return () => window.removeEventListener("popstate", closeOnBack);
  }, [open]);

  function go(path: "/login" | "/signup") {
    close();
    goToLogin(path);
  }

  return (
    <LoginPromptContext value={show}>
      {children}
      <Dialog open={open} onClose={close} title="로그인이 필요한 기능이에요">
        <p className={`text-sub ${styles.description}`}>로그인하면 보던 화면으로 돌아와요.</p>
        <div className={`row wrap ${styles.actions}`}>
          <button type="button" className="btn" onClick={close}>
            취소
          </button>
          <button type="button" className="btn" onClick={() => go("/signup")}>
            회원가입
          </button>
          <button type="button" className="btn primary" onClick={() => go("/login")}>
            로그인
          </button>
        </div>
      </Dialog>
    </LoginPromptContext>
  );
}

/**
 * 로그인해야 쓰는 일을 감싼다. 로그인 전이면 그 일을 하지 않고 로그인 안내 창을 띄운다.
 * 로그인했는지 아직 모르면(`loading`) 아무 일도 하지 않는다.
 *
 * 예: `onClick={() => requireLogin(() => save(posting.id))}`
 */
export function useRequireLogin() {
  const show = useContext(LoginPromptContext);
  const { status } = useSession();
  if (!show) {
    throw new Error("useRequireLogin은 LoginPromptProvider 안에서만 쓸 수 있다");
  }
  return (action: () => void) => {
    if (status === "user") action();
    if (status === "guest") show();
  };
}

/** 로그인 전에만 보이는 자물쇠. 로그인이 필요한 버튼의 글 뒤에 넣는다. */
export function LoginLock() {
  const { status } = useSession();
  return status === "guest" ? <Lock /> : null;
}
