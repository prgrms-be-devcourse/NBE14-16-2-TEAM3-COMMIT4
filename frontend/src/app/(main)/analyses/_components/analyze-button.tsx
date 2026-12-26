"use client";

import { useState } from "react";

import { LoginLock, useRequireLogin } from "@/components/login-prompt";
import { useCloseOnBack } from "@/components/use-close-on-back";
import { useSession } from "@/lib/auth/session";

import { AnalyzeDialog } from "./analyze-dialog";

/** '맞춤 서류 분석하기' 버튼과 분석 창. 그 공고를 담았으면 지원에 붙인 문서는 서버가 처음 값으로 준다. */
export function AnalyzeButton({ postingId }: { postingId: number }) {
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
        className="btn primary"
        onClick={() => requireLogin(() => setOpenedBy(user?.id ?? null))}
      >
        맞춤 서류 분석하기
        <LoginLock />
      </button>
      {/* 열 때마다 새로 그려 지난번에 고른 것과 안내가 남지 않게 한다. */}
      {openedBy !== null && openedBy === user?.id && (
        <AnalyzeDialog postingId={postingId} userId={openedBy} onClose={close} />
      )}
    </>
  );
}
