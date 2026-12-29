"use client";

import { useState } from "react";

import { PageHead } from "@/components/page-head";
import { useSession } from "@/lib/auth/session";

import type { ApplicationStatus } from "../../jobs/_lib/types";
import { ApplicationRows } from "./application-rows";
import { Board } from "./board";
import { StatusConfirm } from "./status-confirm";
import { useStatusChange } from "./use-status-change";

const VIEWS = {
  board: { name: "보드", description: "카드를 끌어서 다른 칸에 놓으면 상태가 바뀌어요." },
  list: { name: "목록", description: "담은 공고와 진행 상태를 관리해요." },
};
type View = keyof typeof VIEWS;

/** 지원 현황 화면. 로그인한 뒤에만 그린다. */
export function Applications() {
  const { user } = useSession();
  // 회원이 바뀌면 새로 그려 앞사람이 고른 보기와 열어 둔 창을 남기지 않는다.
  return user && <ApplicationViews key={user.id} />;
}

function ApplicationViews() {
  const [view, setView] = useState<View>("board");
  const [status, setStatus] = useState<ApplicationStatus | null>(null);
  const statusChange = useStatusChange();

  return (
    <>
      <PageHead title="지원 현황" description={VIEWS[view].description}>
        <div className="segmented">
          {(Object.keys(VIEWS) as View[]).map((key) => (
            <button
              key={key}
              type="button"
              className={key === view ? "is-on" : undefined}
              aria-pressed={key === view}
              onClick={() => setView(key)}
            >
              {VIEWS[key].name}
            </button>
          ))}
        </div>
      </PageHead>
      {view === "board" ? (
        <Board statusChange={statusChange} />
      ) : (
        <ApplicationRows status={status} onStatusChange={setStatus} statusChange={statusChange} />
      )}
      <StatusConfirm statusChange={statusChange} />
    </>
  );
}
