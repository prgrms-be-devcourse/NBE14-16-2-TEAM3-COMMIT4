"use client";

import { useState } from "react";

import { LoginLock, useRequireLogin } from "@/components/login-prompt";
import { useCloseOnBack } from "@/components/use-close-on-back";
import { useSession } from "@/lib/auth/session";

import { AnalyzeDialog } from "./analyze-dialog";

/**
 * 분석 창을 여는 버튼. 그 공고를 담았으면 지원에 붙인 문서는 서버가 처음 값으로 준다.
 * `again`이면 결과 화면의 '다시 분석'이라, 저장된 결과가 있어도 새로 분석한다.
 */
export function AnalyzeButton({
  postingId,
  again = false,
}: {
  postingId: number;
  again?: boolean;
}) {
  /** 창을 연 회원. 닫혀 있으면 null */
  const [openedBy, setOpenedBy] = useState<number | null>(null);
  const { user } = useSession();
  const requireLogin = useRequireLogin();
  const close = () => setOpenedBy(null);
  // 회원이 바뀌면 고른 것과 보내려던 것을 창과 함께 버린다.
  if (openedBy !== null && openedBy !== user?.id) close();

  useCloseOnBack(openedBy !== null, close);

  return (
    <>
      <button
        type="button"
        className={again ? "btn" : "btn primary"}
        onClick={() => requireLogin(() => setOpenedBy(user?.id ?? null))}
      >
        {again ? "다시 분석" : "맞춤 서류 분석하기"}
        <LoginLock />
      </button>
      {/* 열 때마다 새로 그려 지난번에 고른 것과 안내가 남지 않게 한다. */}
      {openedBy !== null && openedBy === user?.id && (
        <AnalyzeDialog postingId={postingId} userId={openedBy} again={again} onClose={close} />
      )}
    </>
  );
}
