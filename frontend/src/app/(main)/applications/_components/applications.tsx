"use client";

import { useState } from "react";

import { ConfirmDialog } from "@/components/confirm-dialog";
import { PageHead } from "@/components/page-head";
import { useCloseOnBack } from "@/components/use-close-on-back";
import { useSession } from "@/lib/auth/session";

import { APPLICATION_STATUSES } from "../../jobs/_lib/format";
import type { ApplicationStatus } from "../../jobs/_lib/types";
import { ApplicationRows } from "./application-rows";
import styles from "./applications.module.css";
import { Board } from "./board";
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
  const { asking } = statusChange;
  useCloseOnBack(asking !== null, statusChange.cancel);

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
      <ConfirmDialog
        open={asking !== null}
        onClose={statusChange.cancel}
        title={
          asking
            ? `'${asking.application.posting.companyName}' 지원을 '${APPLICATION_STATUSES[asking.to].name}'(으)로 바꿀까요?`
            : ""
        }
        description={
          <>
            {asking?.noDocuments && (
              <strong className={styles.warning}>붙인 문서가 없어요. 그래도 바꿀까요?</strong>
            )}
            바꾸면 붙인 문서를 고칠 수 없어요. &apos;준비 중&apos;으로 되돌리면 다시 고칠 수 있어요.
          </>
        }
        confirmLabel="바꾸기"
        tone="primary"
        onConfirm={statusChange.confirm}
      />
    </>
  );
}
