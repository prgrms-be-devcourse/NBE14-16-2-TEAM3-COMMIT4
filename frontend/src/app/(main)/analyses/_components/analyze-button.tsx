"use client";

import { useState } from "react";

import { LoginLock, useRequireLogin } from "@/components/login-prompt";
import { useCloseOnBack } from "@/components/use-close-on-back";

import { AnalyzeDialog } from "./analyze-dialog";

/** '맞춤 서류 분석하기' 버튼과 분석 창. 지원 상세에서는 `applicationId`를 함께 넘긴다. */
export function AnalyzeButton({
  postingId,
  applicationId,
}: {
  postingId: number;
  applicationId?: number;
}) {
  const [open, setOpen] = useState(false);
  const requireLogin = useRequireLogin();
  const close = () => setOpen(false);

  useCloseOnBack(open, close);

  return (
    <>
      <button
        type="button"
        className="btn primary"
        onClick={() => requireLogin(() => setOpen(true))}
      >
        맞춤 서류 분석하기
        <LoginLock />
      </button>
      {/* 열 때마다 새로 그려 지난번에 고른 것과 안내가 남지 않게 한다. */}
      {open && (
        <AnalyzeDialog postingId={postingId} applicationId={applicationId} onClose={close} />
      )}
    </>
  );
}
