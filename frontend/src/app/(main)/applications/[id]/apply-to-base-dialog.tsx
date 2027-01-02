import Link from "next/link";
import { type ReactNode, useState } from "react";

import { Dialog } from "@/components/dialog";
import dialogStyles from "@/components/dialog.module.css";
import { useCloseOnBack } from "@/components/use-close-on-back";

import { DOC_TYPE_NAMES } from "../../analyses/_lib/format";
import type { DocType } from "../../analyses/_lib/types";
import { mayBeSaved } from "../../documents/_components/upload-dialog";
import { type AppliedToBase, applyToBase, type AttachedDocument } from "../_lib/api";
import styles from "./application-detail.module.css";
import { useDocumentChange } from "./use-document-change";

/** 새 버전은 쌓였지만 AI 검토를 시작하지 못한 이유 */
const SKIPPED: Partial<Record<string, string>> = {
  DAILY_LIMIT_EXCEEDED: "오늘 검토 횟수를 다 썼어요. 직접 쓰기로 검토하거나 내일 다시 해 주세요.",
  DAILY_AI_CALL_LIMIT_EXCEEDED:
    "오늘 서비스 전체의 AI 사용량이 다 찼어요. 직접 쓰기로 검토하거나 내일 다시 해 주세요.",
  AI_CONSENT_REQUIRED:
    "외부 AI 처리에 동의해야 AI 검토를 할 수 있어요. 문서에서 동의하고 검토하거나 직접 쓰기로 검토해 주세요.",
  TEXT_NOT_EXTRACTED: "파일에서 글자를 읽지 못했어요. 문서에서 직접 쓰기로 검토해 주세요.",
  REVIEW_IN_PROGRESS: "다른 AI 검토가 진행 중이에요. 끝난 뒤에 문서에서 검토해 주세요.",
  AI_FEATURE_PAUSED: "지금은 맞춤 분석과 AI 문서 읽기를 잠시 멈췄어요.",
};
/** 서버 오류거나 화면이 모르는 이유일 때 */
const SKIPPED_UNKNOWN =
  "새 버전은 추가됐고 검토만 시작하지 못했어요. 잠시 뒤에 문서에서 검토해 주세요.";

function reviewNotice({ status, reviewSkippedReason }: AppliedToBase) {
  if (status === "PROCESSING") return "AI가 새 버전을 검토하고 있어요.";
  return SKIPPED[reviewSkippedReason ?? ""] ?? SKIPPED_UNKNOWN;
}

/** 이 공고에서 올린 버전을 베이스에도 반영할지 묻고, 결과를 같은 창에 보여 준다. */
export function ApplyToBaseDialog({
  versionId,
  docType,
  document,
  userId,
  onClose,
}: {
  versionId: number;
  docType: DocType;
  document: AttachedDocument;
  userId: number;
  onClose: () => void;
}) {
  /** `UNSURE`는 답을 받지 못해 추가됐는지 알 수 없는 것이다. */
  const [result, setResult] = useState<AppliedToBase | "UNSURE" | null>(null);
  const { submit, busy } = useDocumentChange({
    userId,
    send: () => applyToBase(versionId),
    onSuccess: setResult,
    onError: (error) => {
      // 부를 때마다 새 버전과 검토가 생기므로, 추가됐을 수 있으면 다시 누르게 두지 않는다.
      if (!mayBeSaved(error)) return false;
      setResult("UNSURE");
      return true;
    },
  });
  const close = () => {
    if (!busy) onClose();
  };
  useCloseOnBack(true, close);

  if (result === "UNSURE") {
    return (
      <Result title="서버의 답을 받지 못했어요" documentId={document.documentId} onClose={close}>
        이미 추가됐을 수 있으니 문서에서 확인해 주세요.
      </Result>
    );
  }
  if (result) {
    return (
      <Result
        title={`내 문서에 새 버전(v${result.newVersion.versionNo})으로 추가했어요`}
        documentId={result.documentId}
        onClose={close}
      >
        {reviewNotice(result)} 베이스는 검토 결과를 확인하고 저장할 때 바뀌어요.
      </Result>
    );
  }

  const waiting = busy ? dialogStyles.waiting : "";
  return (
    <Dialog open onClose={close} dismissible={!busy} title="이 버전을 베이스에도 반영할까요?">
      <div className={`col ${styles.dialog}`}>
        <p className="text-sub">
          &apos;반영&apos;을 누르면 내 문서의 &apos;{document.documentName}&apos;에 새 버전으로 쌓고
          AI 검토를 시작해요. 검토 결과를 확인하고 저장하면 베이스 {DOC_TYPE_NAMES[docType]}가 그
          버전으로 바뀌어요. &apos;이 공고에만&apos;을 누르면 이 공고에만 남아요.
        </p>
        <div className={`row ${dialogStyles.actions}`}>
          <button type="button" className={`btn ${waiting}`} aria-disabled={busy} onClick={close}>
            이 공고에만
          </button>
          <button
            type="button"
            className={`btn primary ${waiting}`}
            aria-disabled={busy}
            onClick={() => submit(undefined)}
          >
            반영
          </button>
        </div>
      </div>
    </Dialog>
  );
}

function Result({
  title,
  documentId,
  onClose,
  children,
}: {
  title: string;
  documentId: number;
  onClose: () => void;
  children: ReactNode;
}) {
  return (
    <Dialog open onClose={onClose} title={title}>
      <div className={`col ${styles.dialog}`}>
        <p className="text-sub">{children}</p>
        <div className={`row wrap ${dialogStyles.actions}`}>
          <button type="button" className="btn" onClick={onClose}>
            닫기
          </button>
          <Link href={`/documents/${documentId}`} className="btn primary">
            문서에서 확인하기
          </Link>
        </div>
      </div>
    </Dialog>
  );
}
