"use client";

import { useQueryClient } from "@tanstack/react-query";
import { useEffect, useLayoutEffect } from "react";

import { useSession } from "./session";
import { onSessionChange, restoreSession, retryRestore } from "./token";

/** 화면이 열리면 로그인을 되살리고, 로그인한 회원이 바뀌면 화면에 알린다. */
export function SessionKeeper() {
  const { setUser } = useSession();
  const queryClient = useQueryClient();

  // 화면의 첫 API 호출(useEffect)보다 먼저 시작해야 그 호출이 되살리기를 기다린다.
  useLayoutEffect(() => {
    void restoreSession().then(setUser);
    return onSessionChange((user) => {
      setUser(user);
      // 앞사람이나 로그인 전에 받아 둔 응답을 버린다.
      void queryClient.resetQueries();
    });
  }, [setUser, queryClient]);

  useEffect(() => {
    window.addEventListener("online", retryRestore);
    return () => window.removeEventListener("online", retryRestore);
  }, []);

  return null;
}
