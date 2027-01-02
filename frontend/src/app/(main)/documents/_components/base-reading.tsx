"use client";

import { useQuery, useQueryClient } from "@tanstack/react-query";
import { useId, useRef, useState } from "react";

import { errorMessage } from "@/app/(auth)/_lib/error-message";
import { Dialog } from "@/components/dialog";
import dialogStyles from "@/components/dialog.module.css";
import { useToast } from "@/components/toast";
import { useCloseOnBack } from "@/components/use-close-on-back";
import { ApiError } from "@/lib/api/client";
import { isSessionChanged } from "@/lib/auth/token";

import { consentToAi } from "../../analyses/_lib/api";
import { LoadFailed } from "../../jobs/_components/load-state";
import { retryServerError } from "../../jobs/_lib/api";
import {
  asUser,
  type BaseDocType,
  type DocumentReview,
  type DocumentVersion,
  fetchReview,
  startReview,
} from "../_lib/api";
import { DOC_TYPE_NAMES } from "../_lib/format";
import { useRefresh } from "../_lib/use-refresh";
import styles from "./documents.module.css";
import { ReviewForm } from "./review-form";

/** 베이스로 정하려는 버전 */
export type ReadingTarget = {
  docType: BaseDocType;
  documentName: string;
  version: Pick<DocumentVersion, "id" | "versionNo" | "extractFailed" | "review">;
};

type Step =
  /** 서버가 시작했다고 답하기 전. 동의나 횟수 때문에 시작하지 못할 수 있다. */
  | { name: "starting" }
  /** `versionId`의 검토를 지켜보다가 끝나면 결과를 확인받는다. `saved`면 이미 끝난 것이다. */
  | { name: "reading"; versionId: number; saved: boolean }
  | { name: "consent" }
  /** `notice`는 창을 닫은 뒤에 알릴 글이다. 다시 읽을 수 있으면 두지 않는다. */
  | { name: "stopped"; message: string; canRetry: boolean; notice?: string }
  | { name: "manual"; message: string };

const POLL_MS = 2000;
/** 상태를 묻다 잇달아 이만큼 더 실패하면 묻기를 멈추고 알린다. */
const POLL_RETRIES = 2;

const codeOf = (error: unknown) => (error instanceof ApiError ? error.code : null);

type Known = { data?: Pick<DocumentReview, "id" | "status"> | null; error: Error | null };

/** `lost`는 상태를 못 읽은 것이다. 검토는 돌고 있을 수 있다. */
function progressOf({ data, error }: Known) {
  // 기다리던 검토가 없다고 하면 서버가 도중에 멈춘 것이다(명세 3-13).
  if (error) return codeOf(error) === "REVIEW_NOT_FOUND" ? "failed" : "lost";
  if (!data || data.status === "PROCESSING") return "reading";
  return data.id === null ? "failed" : "done";
}

function useReview(versionId: number) {
  return useQuery({
    queryKey: ["document-review", versionId],
    queryFn: ({ signal }) => fetchReview(versionId, signal),
    retry: (count, error) => retryServerError(0, error) && count < POLL_RETRIES,
    staleTime: 0,
    refetchInterval: ({ state }) => (progressOf(state) === "reading" ? POLL_MS : false),
  });
}

/** 베이스로 정하기: AI 로 읽고, 읽은 내용을 확인받아 베이스로 저장한다. `dialog`를 화면에 그려 둔다. */
export function useBaseReading(userId: number) {
  const queryClient = useQueryClient();
  const refresh = useRefresh();
  const [current, setCurrent] = useState<{ target: ReadingTarget; step: Step } | null>(null);
  const toast = useToast();
  /** 지금 창에 띄운 것. 늦게 온 답을 창에 보여 줄지 알림으로 알릴지 가른다. */
  const shown = useRef<ReadingTarget | null>(null);
  const close = () => {
    shown.current = null;
    setCurrent(null);
  };
  useCloseOnBack(current !== null, close);

  /** 기다리는 사이에 창을 닫았거나 다른 버전을 열었으면 넘어간다. */
  const move = (target: ReadingTarget, step: Step) =>
    setCurrent((now) => (now?.target === target ? { target, step } : now));

  async function start(target: ReadingTarget, consent = false) {
    move(target, { name: "starting" });
    try {
      const { documentVersionId, status } = await asUser(userId, async () => {
        if (consent) {
          await consentToAi();
          void queryClient.invalidateQueries({ queryKey: ["me"] });
        }
        return startReview(target.version.id);
      });
      void refresh();
      const saved = status !== "PROCESSING";
      move(target, { name: "reading", versionId: documentVersionId, saved });
    } catch (error) {
      if (isSessionChanged(error)) return;
      void refresh();
      const step = stepAfter(error, target);
      move(target, step);
      const message = noticeOf(step, target);
      if (message && shown.current?.version.id !== target.version.id) toast(message);
    }
  }

  function open(chosen: ReadingTarget) {
    const target = { ...chosen };
    const { id, review, extractFailed } = target.version;
    const show = (step: Step) => setCurrent({ target, step });
    shown.current = target;
    if (review && (review.id !== null || review.status === "PROCESSING")) {
      show({ name: "reading", versionId: id, saved: review.status !== "PROCESSING" });
    } else if (extractFailed) {
      show({ name: "manual", message: UNREADABLE });
    } else {
      show({ name: "starting" });
      void start(target);
    }
  }

  return { open, dialog: current && draw(current) };

  function draw({ target, step }: { target: ReadingTarget; step: Step }) {
    const pickManually = () =>
      move(target, { name: "manual", message: "AI가 읽지 않은 문서예요. 직접 골라 주세요." });
    const form = { userId, target, onClose: close };

    switch (step.name) {
      case "starting":
        return <Waiting docType={target.docType} state="starting" onClose={close} />;
      case "reading":
        return (
          <Reading
            {...form}
            versionId={step.versionId}
            saved={step.saved}
            onRetry={() => start(target)}
            onManual={pickManually}
          />
        );
      case "consent":
        return (
          <Choice
            title="문서가 외부 AI 서비스에서 처리돼요"
            description="읽는 데 필요한 내용만 보내요. 동의하면 읽기를 시작해요."
            onClose={close}
            onManual={pickManually}
            action="동의하고 읽기"
            onAction={() => start(target, true)}
          />
        );
      case "stopped":
        return (
          <Choice
            title={UNFINISHED}
            description={step.message}
            onClose={close}
            onManual={pickManually}
            action={step.canRetry ? "다시 읽기" : undefined}
            onAction={() => start(target)}
          />
        );
      case "manual":
        return (
          <ReviewForm
            {...form}
            review={null}
            description={step.message}
            onAlreadySaved={() =>
              move(target, { name: "reading", versionId: target.version.id, saved: true })
            }
          />
        );
    }
  }
}

const UNREADABLE = "이 파일은 내용을 읽지 못했어요. 직접 골라 주세요.";
const UNFINISHED = "문서를 읽지 못했어요";
const NO_CALLS_LEFT = "오늘 AI로 읽을 수 있는 횟수를 다 썼어요";

/** AI 검토를 시작하지 못한 까닭에 따라 다음에 보여 줄 것 */
function stepAfter(error: unknown, { version }: ReadingTarget): Step {
  switch (codeOf(error)) {
    case "AI_CONSENT_REQUIRED":
      return { name: "consent" };
    case "TEXT_NOT_EXTRACTED":
      return { name: "manual", message: UNREADABLE };
    case "REVIEW_IN_PROGRESS":
      // 서버는 같은 버전만 막는다. 이미 돌고 있는 이 버전의 검토를 기다린다.
      return { name: "reading", versionId: version.id, saved: false };
    case "DAILY_LIMIT_EXCEEDED":
    case "DAILY_AI_CALL_LIMIT_EXCEEDED":
      return {
        name: "stopped",
        message: `${NO_CALLS_LEFT}. 자정이 지나면 다시 읽을 수 있고, 지금은 직접 고를 수 있어요.`,
        canRetry: false,
        notice: NO_CALLS_LEFT,
      };
    case "AI_FEATURE_PAUSED": {
      const message = errorMessage(error);
      return { name: "stopped", message, canRetry: false, notice: message };
    }
    default:
      return { name: "stopped", message: errorMessage(error), canRetry: true };
  }
}

/** 시작하지 못했는데 창이 이미 닫혔을 때 알릴 글. 시작돼 있으면 알릴 것이 없다. */
function noticeOf(step: Step, { docType }: ReadingTarget) {
  const name = DOC_TYPE_NAMES[docType];
  switch (step.name) {
    case "consent":
      return `AI 처리에 동의하지 않아서 ${name}를 읽지 않았어요`;
    case "manual":
      return step.message;
    case "stopped":
      return step.notice ?? `${name}를 읽지 못했어요. ${step.message}`;
    default:
      return null;
  }
}

function Waiting({
  docType,
  state,
  onClose,
}: {
  docType: BaseDocType;
  state: "starting" | "reading" | "loading";
  onClose: () => void;
}) {
  const name = DOC_TYPE_NAMES[docType];
  const title = { starting: "준비 중", reading: "읽는 중", loading: "불러오는 중" }[state];
  return (
    <Dialog open onClose={onClose} title={title}>
      <div className="empty" role="status">
        <div className="spinner" aria-hidden="true" />
        {state === "starting" && `${name}를 읽을 준비를 하고 있어요`}
        {state === "loading" && "읽은 내용을 불러오고 있어요"}
        {state === "reading" && (
          <>
            <p>AI가 {name}를 읽고 있어요</p>
            <p>닫아도 계속 읽어요</p>
          </>
        )}
      </div>
      <CloseRow onClose={onClose} />
    </Dialog>
  );
}

function CloseRow({ onClose }: { onClose: () => void }) {
  return (
    <div className={`row ${dialogStyles.actions}`}>
      <button type="button" className="btn" onClick={onClose}>
        닫기
      </button>
    </div>
  );
}

function Reading({
  userId,
  target,
  versionId,
  saved,
  onClose,
  onRetry,
  onManual,
}: {
  userId: number;
  target: ReadingTarget;
  versionId: number;
  saved: boolean;
  onClose: () => void;
  onRetry: () => void;
  onManual: () => void;
}) {
  /** 확인받을 결과. 고치는 중에 창이 바뀌지 않게, 한 번 받으면 이것만 쓴다. */
  const [result, setResult] = useState<DocumentReview | null>(null);
  const review = useReview(versionId);
  const progress = progressOf(review);
  // 앞서 받아 둔 것은 지난 실패이거나 고치기 전의 값일 수 있어서 새로 받은 것만 쓴다.
  const received = review.isFetchedAfterMount;
  if (!result && received && progress === "done") setResult(review.data!);

  if (result) {
    const { documentName, version } = target;
    return (
      <ReviewForm
        userId={userId}
        target={target}
        review={result}
        description={`'${documentName} v${version.versionNo}'에서 찾은 기술과 꼬리표예요. 틀린 곳은 고쳐 주세요. 추천 계산과 맞춤 요약에 써요.`}
        onClose={onClose}
      />
    );
  }
  if (received && progress === "lost") {
    return (
      <Dialog open onClose={onClose} title="읽는 중">
        <LoadFailed error={review.error!} onRetry={review.refetch} />
        <CloseRow onClose={onClose} />
      </Dialog>
    );
  }
  if (received && progress === "failed") {
    return (
      <Choice
        title={UNFINISHED}
        description="횟수는 쓰지 않았어요. 다시 읽거나 직접 고를 수 있어요."
        onClose={onClose}
        onManual={onManual}
        action="다시 읽기"
        onAction={onRetry}
      />
    );
  }
  return (
    <Waiting
      docType={target.docType}
      state={saved && !received ? "loading" : "reading"}
      onClose={onClose}
    />
  );
}

/** AI 가 읽지 않았을 때 어떻게 할지 묻는 창. `action`이 없으면 직접 고르기만 할 수 있다. */
function Choice({
  title,
  description,
  onClose,
  onManual,
  action,
  onAction,
}: {
  title: string;
  description: string;
  onClose: () => void;
  onManual: () => void;
  action?: string;
  onAction: () => void;
}) {
  const descriptionId = useId();
  return (
    <Dialog open onClose={onClose} title={title} describedBy={descriptionId}>
      <p id={descriptionId} className={`text-sub ${dialogStyles.description}`}>
        {description}
        <br />
        직접 고르면 이 버전은 AI로 읽지 않아요.
      </p>
      <div className={`row wrap ${dialogStyles.actions}`}>
        <button type="button" className="btn" onClick={onClose}>
          취소
        </button>
        <button type="button" className={action ? "btn" : "btn primary"} onClick={onManual}>
          직접 고르기
        </button>
        {action && (
          <button type="button" className="btn primary" onClick={onAction}>
            {action}
          </button>
        )}
      </div>
    </Dialog>
  );
}

/** 베이스가 아직 없는 종류의 문서를 AI 가 읽고 있거나 다 읽었다고 알리고, 확인으로 잇는다. */
export function ReadingNote({
  target,
  onOpen,
}: {
  target: ReadingTarget;
  onOpen: (target: ReadingTarget) => void;
}) {
  const review = useReview(target.version.id);
  // 새로 받기 전에는 화면이 이미 아는 상태로 말한다.
  const known: Known = review.isFetchedAfterMount
    ? review
    : { data: target.version.review, error: null };
  const progress = progressOf(known);
  if (codeOf(known.error) === "NOT_FOUND") return null;

  const name = DOC_TYPE_NAMES[target.docType];
  const messages: Record<typeof progress, string> = {
    reading: `AI가 ${name}를 읽고 있어요. 다 읽으면 여기에서 알려 드릴게요.`,
    done: `${name}를 다 읽었어요. 결과를 확인하고 저장하면 베이스가 돼요.`,
    failed: `AI가 ${name}를 읽지 못했어요. 다시 읽거나 직접 골라서 베이스로 정할 수 있어요.`,
    lost: `${name}를 다 읽었는지 확인하지 못했어요.`,
  };
  /** 받은 상태에서 이어 간다. 실패했으면 처음부터 다시 읽는다. */
  const latest = progress === "done" ? { id: known.data!.id, status: "DONE" as const } : null;
  return (
    <div className={`note row between wrap ${styles.note}`}>
      <span role="status">{messages[progress]}</span>
      {progress === "lost" && (
        <button type="button" className="btn sm" onClick={() => review.refetch()}>
          다시 확인
        </button>
      )}
      {(progress === "done" || progress === "failed") && (
        <button
          type="button"
          className="btn sm"
          onClick={() => onOpen({ ...target, version: { ...target.version, review: latest } })}
        >
          {progress === "done" ? "결과 확인하기" : "베이스로 정하기"}
        </button>
      )}
    </div>
  );
}
