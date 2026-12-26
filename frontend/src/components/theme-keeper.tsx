"use client";

import { useMutation, useQueryClient } from "@tanstack/react-query";
import { useEffect, useEffectEvent, useRef } from "react";

import { accountQuery, updateAccount } from "@/lib/auth/account";
import { useSession } from "@/lib/auth/session";
import { isSessionChanged, requireSameUser } from "@/lib/auth/token";
import { applyTheme, getTheme, onThemeChosen, type Theme } from "@/lib/theme";

import { useToast } from "./toast";

/**
 * 화면 설정(밝은/어두운)을 계정과 맞춘다.
 *
 * 로그인하면 계정에 저장된 화면을 보여 주고, 직접 고르면 계정에 저장한다.
 * 로그인하기 전에 이 화면에서 직접 고른 것이 있으면 그것을 따르고 계정에 저장한다.
 */
export function ThemeKeeper() {
  const { user } = useSession();
  const queryClient = useQueryClient();
  const toast = useToast();
  const chosenBeforeLogin = useRef(false);
  const choices = useRef(0);

  const { mutate: save } = useMutation({
    mutationFn: async ({ userId, theme }: { userId: number; theme: Theme }) => {
      requireSameUser(userId);
      await updateAccount({ theme });
    },
    // 빠르게 여러 번 바꿔도 누른 순서대로 저장한다.
    scope: { id: "theme" },
    networkMode: "always",
    onError: (error) => {
      if (!isSessionChanged(error)) toast("화면 설정을 계정에 저장하지 못했어요");
    },
  });

  const choose = useEffectEvent(() => {
    choices.current += 1;
    if (user) save({ userId: user.id, theme: getTheme() });
    else chosenBeforeLogin.current = true;
  });
  useEffect(() => onThemeChosen(() => choose()), []);

  const startWith = useEffectEvent(async (userId: number, isCurrent: () => boolean) => {
    if (chosenBeforeLogin.current) {
      chosenBeforeLogin.current = false;
      save({ userId, theme: getTheme() });
      return;
    }
    if (user?.theme) {
      applyTheme(user.theme);
      return;
    }
    const before = choices.current;
    try {
      const { theme } = await queryClient.fetchQuery(accountQuery(userId));
      // 기다리는 사이에 직접 골랐으면 그것을 둔다.
      if (isCurrent() && choices.current === before) applyTheme(theme);
    } catch {
      // 읽지 못하면 지금 화면을 그대로 둔다.
    }
  });
  const userId = user?.id;
  useEffect(() => {
    if (!userId) return;
    let current = true;
    void startWith(userId, () => current);
    return () => {
      current = false;
    };
  }, [userId]);

  return null;
}
