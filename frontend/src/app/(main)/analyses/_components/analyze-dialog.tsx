"use client";

import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import Link from "next/link";
import { useRouter } from "next/navigation";
import { useCallback, useEffect, useEffectEvent, useRef, useState } from "react";

import { errorMessage } from "@/app/(auth)/_lib/error-message";
import { Dialog } from "@/components/dialog";
import { useToast } from "@/components/toast";
import { ApiError } from "@/lib/api/client";
import { isSessionChanged, requireSameUser } from "@/lib/auth/token";

import { LoadFailed, Loading } from "../../jobs/_components/load-state";
import { fetchPosting, retryServerError } from "../../jobs/_lib/api";
import type { PostingDetail } from "../../jobs/_lib/types";
import { sourceLink } from "../../jobs/[id]/source-link";
import {
  consentToAi,
  fetchAnalysisOptions,
  fetchCurrentAnalysis,
  fetchLatestAnalysis,
  startAnalysis,
} from "../_lib/api";
import type {
  AnalysisCurrent,
  AnalysisOptions,
  AnalysisStart,
  AnalysisSummary,
  DocType,
  DocumentOption,
  DocumentSelection,
} from "../_lib/types";
import styles from "./analyze-dialog.module.css";

const DOC_TYPES: [DocType, string][] = [
  ["RESUME", "이력서"],
  ["PORTFOLIO", "포트폴리오"],
  ["COVER_LETTER", "자기소개서"],
];

const CONSENT = {
  title: "문서가 외부 AI 서비스에서 처리돼요",
  body: "고른 문서의 내용을 AI 서비스에 보내 분석해요.",
  confirm: "동의하고 분석하기",
};

/** 종류마다 고른 값. 보내지 않으면 빈 글이다. */
type Picked = Record<DocType, string>;

const valueOf = (option: DocumentOption) => `${option.source}:${option.versionId}`;

const CURRENT = ["analysis-current"];
const POLL_MS = 2000;
/** 상태를 묻다 잇달아 이만큼 더 실패하면 묻기를 멈추고 알린다. */
const POLL_RETRIES = 2;

type Start = {
  /** 시작을 알린 시각. 창을 다시 열어 이어 보는 분석은 모르므로 null */
  startedAt: string | null;
};

/** 맞춤 서류 분석 창. 닫으면 묻기를 멈추고, 다시 열면 상태를 읽어 이어 보여 준다. */
export function AnalyzeDialog({
  postingId,
  userId,
  again,
  onClose,
}: {
  postingId: number;
  /** 창을 연 회원. 다른 회원으로는 아무것도 보내지 않는다. */
  userId: number;
  /** '다시 분석'으로 열었다. 저장된 결과가 있어도 새로 분석한다. */
  again: boolean;
  onClose: () => void;
}) {
  const router = useRouter();
  const client = useQueryClient();
  const toast = useToast();
  const [waiting, setWaiting] = useState<Start | null>(null);
  const [picked, setPicked] = useState<Picked | null>(null);
  /** 동의를 받으면 보낼 요청 */
  const [asking, setAsking] = useState<AnalysisStart | null>(null);
  /** 동의를 묻는 사이에 고른 문서가 사라져 다시 골라야 한다 */
  const [changed, setChanged] = useState(false);
  const [cancelled, setCancelled] = useState(false);
  const alive = useRef(true);
  useEffect(() => {
    alive.current = true;
    return () => {
      alive.current = false;
    };
  }, []);

  const isMine = (data: AnalysisCurrent | undefined) =>
    data?.status === "PENDING" && data.postingId === postingId;

  // 목록 화면의 `useCurrentAnalysis`는 못 읽으면 없는 것으로 보므로, 기다릴 때는 직접 읽는다.
  const current = useQuery({
    queryKey: CURRENT,
    queryFn: ({ signal }) => fetchCurrentAnalysis(signal),
    // 잠깐 끊긴 것은 다시 묻는다. 로그인 문제처럼 다시 해도 같은 것은 바로 멈춘다.
    retry: (count, error) => waiting !== null && !isClientError(error) && count < POLL_RETRIES,
    staleTime: 0,
    refetchOnMount: "always",
    refetchInterval: ({ state }) =>
      waiting && isMine(state.data) && state.status !== "error" ? POLL_MS : false,
  });
  // 이어 보는 분석은 시작한 시각을 몰라, 지금까지의 마지막 결과 뒤에 생긴 것만 그 결과로 본다.
  const before = useQuery({
    queryKey: ["analysis-before", postingId],
    queryFn: async ({ signal }) => (await fetchLatestAnalysis(postingId, signal))?.id ?? 0,
    enabled: waiting !== null && waiting.startedAt === null,
    staleTime: Infinity,
    gcTime: 0,
    retry: false,
    // 못 읽은 것을 나중에 다시 읽으면 기다리던 결과가 '앞의 결과'가 될 수 있다.
    refetchOnWindowFocus: false,
    refetchOnReconnect: false,
  });
  // 남은 횟수와 동의 여부가 옛것이면 안 되므로 받아 둔 값을 남기지 않는다.
  const options = useQuery({
    queryKey: ["analysis-options", postingId],
    queryFn: ({ signal }) => fetchAnalysisOptions(postingId, signal),
    staleTime: 0,
    gcTime: 0,
    retry: retryServerError,
  });
  const posting = useQuery({
    queryKey: ["posting", String(postingId)],
    queryFn: ({ signal }) => fetchPosting(String(postingId), signal),
    retry: retryServerError,
  });

  // 열기 전에 받아 둔 상태는 지난 것일 수 있어, 새로 읽은 것만 믿는다.
  const latest = current.isFetchedAfterMount && !current.isError ? current.data : undefined;
  if (!waiting && isMine(latest)) {
    setWaiting({ startedAt: null });
  }
  const known = before.isError ? null : before.data;
  const judge = (after: AnalysisSummary | null | undefined | "unreadable") =>
    waiting ? outcomeOf(current.data, postingId, waiting.startedAt, known, after) : null;
  // 상태만으로 새 결과가 안 보이면, 끝을 알리기 전에 이 공고의 마지막 분석을 읽는다.
  const after = useQuery({
    // 끝난 상태가 달라지면 다시 읽는다.
    queryKey: ["analysis-after", postingId, current.data?.finishedAt],
    queryFn: ({ signal }) => fetchLatestAnalysis(postingId, signal),
    enabled: judge(undefined)?.kind === "check",
    staleTime: Infinity,
    gcTime: 0,
    retry: false,
  });
  const judged = judge(after.isError ? "unreadable" : after.data);
  const outcome = judged?.kind === "check" ? null : judged;

  const refresh = useCallback(
    (keys: string[]) => keys.forEach((key) => client.invalidateQueries({ queryKey: [key] })),
    [client],
  );
  // 창을 닫아 둔 사이에 분석이 끝났을 수 있다.
  useEffect(() => refresh(["analyses", "ai-usage"]), [refresh]);

  const ended = outcome?.kind;
  const finished = outcome?.kind === "result" ? outcome.analysisId : null;
  const showResult = useEffectEvent((analysisId: number) => {
    onClose();
    router.push(`/analyses/${analysisId}`);
  });
  useEffect(() => {
    if (!ended) return;
    refresh(["analysis-current", "analyses", "ai-usage"]);
    if (finished !== null) showResult(finished);
  }, [ended, finished, refresh]);

  /** 받아 둔 지난 상태를 지우고 이 공고를 기다린다. 끝은 이 뒤에 물은 답으로만 본다. */
  async function wait(startedAt: string) {
    await client.cancelQueries({ queryKey: CURRENT });
    client.setQueryData<AnalysisCurrent>(CURRENT, {
      postingId,
      status: "PENDING",
      analysisId: null,
      finishedAt: null,
      progressPercent: 0,
    });
    setWaiting({ startedAt });
  }

  // 화면이 '요청 중'으로 다시 그려지기 전에 또 누르면 버튼만으로는 막지 못한다.
  const sending = useRef(false);
  const start = useMutation({
    onSettled: () => {
      sending.current = false;
    },
    // `mutate`에 넘긴 것은 창을 닫으면 불리지 않는다. 닫은 뒤의 실패는 여기에서 알린다.
    onError: (error) => {
      if (!alive.current && !isSessionChanged(error)) toast(errorMessage(error));
    },
    mutationFn: async ({ request, consent }: { request: AnalysisStart; consent: boolean }) => {
      requireSameUser(userId);
      if (consent) {
        await consentToAi();
        // 동의를 기다리는 사이에 창을 닫았거나 회원이 바뀌었으면 분석은 시작하지 않는다.
        if (!alive.current) return null;
        requireSameUser(userId);
        // 여기부터의 실패는 고르기 화면에서 알린다.
        setAsking(null);
        options.refetch();
      }
      return startAnalysis(request);
    },
  });

  // 창을 닫은 뒤에 온 답으로는 화면을 옮기지 않으려고 `mutate`에 넘긴다.
  function send(request: AnalysisStart, consent = false) {
    if (sending.current) return;
    sending.current = true;
    start.mutate(
      { request, consent },
      {
        onSuccess: (started) => {
          if (!started) return;
          if (started.reused) {
            onClose();
            router.push(`/analyses/${started.id}`);
          } else {
            wait(started.startedAt);
          }
        },
        onError: (error) => {
          if (!(error instanceof ApiError)) return;
          if (error.code === "AI_CONSENT_REQUIRED") setAsking(request);
          if (error.code === "DAILY_LIMIT_EXCEEDED") options.refetch();
          if (error.code === "ANALYSIS_IN_PROGRESS") {
            if (error.details.postingId === postingId) wait(String(error.details.startedAt));
            else current.refetch();
          }
        },
      },
    );
  }

  // 고른 뒤에 목록에서 빠진 문서는 화면에 보이는 대로 '보내지 않기'다.
  const values = options.data
    ? available(options.data, picked ?? defaultValues(options.data))
    : null;
  if (
    asking &&
    values &&
    !start.isPending &&
    JSON.stringify(documentsOf(values)) !== JSON.stringify(asking.documents)
  ) {
    setAsking(null);
    setChanged(true);
  }

  function body() {
    if (ended === "failed") {
      return (
        <Failed
          onClose={onClose}
          onRetry={() => {
            setWaiting(null);
            client.removeQueries({ queryKey: ["analysis-before", postingId] });
            client.removeQueries({ queryKey: ["analysis-after", postingId] });
            start.reset();
            options.refetch();
          }}
        />
      );
    }
    if (ended === "unknown") {
      return <Unverified onClose={onClose} />;
    }
    if (latest?.status === "PENDING" && latest.postingId !== postingId) {
      return <OtherPosting postingId={latest.postingId} onClose={onClose} />;
    }
    if (waiting) {
      const percent = finished ? 100 : (current.data?.progressPercent ?? 0);
      return (
        <Progress
          percent={percent}
          onCheck={current.isError ? () => current.refetch() : undefined}
          onClose={onClose}
        />
      );
    }
    if (!current.isFetchedAfterMount) {
      return <Loading />;
    }
    const notReady = [start.error, options.error].find(isNotReady);
    if (notReady) {
      return <NotReady message={notReady.message} posting={posting.data} onClose={onClose} />;
    }
    if (!options.data || !values) {
      return options.error ? (
        <LoadFailed error={options.error} onRetry={options.refetch} />
      ) : (
        <Loading />
      );
    }
    if (asking) {
      return (
        <Consent
          error={start.error}
          pending={start.isPending}
          onCancel={() => {
            setCancelled(true);
            setAsking(null);
            start.reset();
          }}
          onAgree={() => send(asking, true)}
        />
      );
    }
    return (
      <ChooseForm
        options={options.data}
        posting={posting.data}
        picked={values}
        onPick={(next) => {
          setChanged(false);
          setPicked(next);
        }}
        changed={changed}
        again={again}
        focusSubmit={cancelled}
        error={start.error}
        pending={start.isPending}
        onClose={onClose}
        onSubmit={() => {
          setChanged(false);
          const request: AnalysisStart = { postingId, documents: documentsOf(values) };
          if (again) request.forceNew = true;
          if (options.data.aiConsentRequired) {
            start.reset();
            setAsking(request);
          } else {
            send(request);
          }
        }}
      />
    );
  }

  const consenting = asking !== null && !waiting;
  return (
    <Dialog open onClose={onClose} title={consenting ? CONSENT.title : "맞춤 서류 분석"}>
      {body()}
    </Dialog>
  );
}

type Outcome =
  | { kind: "result"; analysisId: number }
  | { kind: "failed" }
  /** 끝났지만 온 결과가 기다리던 것인지 알 수 없다 */
  | { kind: "unknown" };

/**
 * 기다리던 분석이 어떻게 끝났는지. 아직이면 null.
 *
 * 상태는 마지막으로 끝난 분석 하나만 알려 주어, 그 뒤에 끝난 다른 분석이 내 결과를 가릴 수 있다.
 * 그래서 상태에 새 결과가 없으면 이 공고의 마지막 분석을 읽어 본 뒤에만 실패를 알린다.
 *
 * @param before 이어 보기를 시작할 때의 마지막 결과 id. 읽는 중이면 undefined, 못 읽었으면 null
 * @param after 지금 이 공고의 마지막 분석. 아직 안 읽었으면 undefined, 없으면 null
 */
function outcomeOf(
  data: AnalysisCurrent | undefined,
  postingId: number,
  startedAt: string | null,
  before: number | null | undefined,
  after: AnalysisSummary | null | undefined | "unreadable",
): Outcome | { kind: "check" } | null {
  if (data === undefined || data?.status === "PENDING") return null;
  if (startedAt === null && before === undefined) return null;
  const isNew = (id: number, finishedAt: string | null) =>
    startedAt !== null ? notBefore(finishedAt, startedAt) : before !== null && id > before!;
  const mine = data?.postingId === postingId;
  if (mine && data.analysisId !== null && isNew(data.analysisId, data.finishedAt)) {
    return { kind: "result", analysisId: data.analysisId };
  }
  // 앞의 결과를 모르면 목록을 읽어도 새 것인지 가릴 수 없다.
  if (startedAt === null && before === null) return { kind: "unknown" };
  if (after === undefined) return { kind: "check" };
  if (after === "unreadable") return { kind: "unknown" };
  if (after && isNew(after.id, after.createdAt)) return { kind: "result", analysisId: after.id };
  // 이 공고가 실패했다고 하거나, 내 분석을 시작한 뒤로 아무 기록도 없으면 실패다.
  const failed =
    data === null ||
    (mine && data.status === "FAILED") ||
    (startedAt !== null && !notBefore(data.finishedAt, startedAt));
  return failed ? { kind: "failed" } : { kind: "unknown" };
}

function notBefore(time: string | null, startedAt: string) {
  return Date.parse(time ?? "") >= Date.parse(startedAt);
}

function isClientError(error: Error) {
  return error instanceof ApiError && error.status >= 400 && error.status < 500;
}

function Unverified({ onClose }: { onClose: () => void }) {
  return (
    <div className="col">
      <p role="alert">분석 결과를 확인하지 못했어요.</p>
      <div className={`row ${styles.actions}`}>
        <button type="button" className="btn" onClick={onClose}>
          닫기
        </button>
        <Link href="/analyses" className="btn primary" onClick={onClose}>
          지난 분석
        </Link>
      </div>
    </div>
  );
}

function Progress({
  percent,
  onCheck,
  onClose,
}: {
  percent: number;
  /** 상태를 못 읽어 묻기를 멈췄을 때 다시 묻는다 */
  onCheck?: () => void;
  onClose: () => void;
}) {
  return (
    <div className="col">
      <p>분석하고 있어요. {percent}%</p>
      <div
        className={`bar ${styles.bar}`}
        role="progressbar"
        aria-label="분석 진행률"
        aria-valuemin={0}
        aria-valuemax={100}
        aria-valuenow={percent}
      >
        <i style={{ width: `${percent}%` }} />
      </div>
      {onCheck ? (
        <p className="note" role="alert">
          분석 상태를 확인하지 못하고 있어요.
        </p>
      ) : (
        <p className="hint">창을 닫아도 분석은 계속돼요.</p>
      )}
      <div className={`row ${styles.actions}`}>
        <button type="button" className="btn" onClick={onClose}>
          닫기
        </button>
        {onCheck && (
          <button type="button" className="btn primary" onClick={onCheck}>
            다시 확인
          </button>
        )}
      </div>
    </div>
  );
}

function Failed({ onClose, onRetry }: { onClose: () => void; onRetry: () => void }) {
  return (
    <div className="col">
      <p role="alert">분석하지 못했어요. 횟수는 쓰지 않았어요.</p>
      <div className={`row ${styles.actions}`}>
        <button type="button" className="btn" onClick={onClose}>
          닫기
        </button>
        <button type="button" className="btn primary" onClick={onRetry}>
          다시 하기
        </button>
      </div>
    </div>
  );
}

function OtherPosting({ postingId, onClose }: { postingId: number | null; onClose: () => void }) {
  return (
    <div className="col">
      <p>다른 공고를 분석하고 있어요.</p>
      <div className={`row wrap ${styles.actions}`}>
        <button type="button" className="btn" onClick={onClose}>
          닫기
        </button>
        {postingId !== null && (
          <Link href={`/jobs/${postingId}`} className="btn" onClick={onClose}>
            그 공고 보기
          </Link>
        )}
      </div>
    </div>
  );
}

function Consent({
  error,
  pending,
  onCancel,
  onAgree,
}: {
  error: Error | null;
  pending: boolean;
  onCancel: () => void;
  onAgree: () => void;
}) {
  // 서버가 동의를 요구해 이 창에 온 것은 안내할 실패가 아니다.
  const failure = error instanceof ApiError && error.code === "AI_CONSENT_REQUIRED" ? null : error;
  // 누른 버튼이 사라지므로 안내를 읽게 초점을 옮긴다.
  const body = useRef<HTMLParagraphElement>(null);
  useEffect(() => body.current?.focus(), []);
  return (
    <div className="col">
      <p ref={body} tabIndex={-1} className="text-sub">
        {CONSENT.body}
      </p>
      {failure && (
        <p className="note" role="alert">
          {failure.message}
        </p>
      )}
      <div className={`row ${styles.actions}`}>
        <button type="button" className="btn" disabled={pending} onClick={onCancel}>
          취소
        </button>
        <button type="button" className="btn primary" disabled={pending} onClick={onAgree}>
          {CONSENT.confirm}
        </button>
      </div>
    </div>
  );
}

function isNotReady(error: Error | null): error is ApiError {
  return error instanceof ApiError && error.code === "REQUIREMENTS_NOT_READY";
}

function NotReady({
  message,
  posting,
  onClose,
}: {
  message: string;
  posting?: PostingDetail;
  onClose: () => void;
}) {
  const link = posting && sourceLink(posting);
  return (
    <div className="col">
      <p>{message}</p>
      <div className={`row wrap ${styles.actions}`}>
        <button type="button" className="btn" onClick={onClose}>
          닫기
        </button>
        {link && (
          <a className="btn" href={link.href} target="_blank" rel="noopener noreferrer">
            원문 보기
          </a>
        )}
      </div>
    </div>
  );
}

function ChooseForm({
  options,
  posting,
  picked,
  onPick,
  error,
  pending,
  onClose,
  changed,
  again,
  focusSubmit,
  onSubmit,
}: {
  options: AnalysisOptions;
  posting?: PostingDetail;
  picked: Picked;
  onPick: (picked: Picked) => void;
  error: Error | null;
  pending: boolean;
  onClose: () => void;
  changed: boolean;
  again: boolean;
  /** 동의를 취소하고 돌아왔으면 '분석하기'에 초점을 둔다 */
  focusSubmit: boolean;
  onSubmit: () => void;
}) {
  const submit = useRef<HTMLButtonElement>(null);
  useEffect(() => {
    if (focusSubmit) submit.current?.focus();
  }, [focusSubmit]);
  const { limit, remaining } = options.usage;
  const unreadable = DOC_TYPES.flatMap(([type]) => options.choices[type]).filter(
    (option) => !option.readable,
  );
  const none = Object.values(picked).every((value) => !value);

  return (
    <form
      className="col"
      onSubmit={(event) => {
        event.preventDefault();
        onSubmit();
      }}
    >
      <div className="row wrap">
        <span className="tag">
          오늘 남은 횟수 {remaining} / {limit}
        </span>
      </div>
      {posting && (
        <p className="text-sub">
          공고: <b className="fg-text">{`${posting.company.name} · ${posting.title}`}</b>
        </p>
      )}
      {DOC_TYPES.map(([type, name]) => (
        <label key={type} className="field">
          {name}
          <select
            value={picked[type]}
            disabled={pending}
            onChange={(event) => onPick({ ...picked, [type]: event.target.value })}
          >
            <option value="">보내지 않기</option>
            {options.choices[type].map((option) => (
              <option key={valueOf(option)} value={valueOf(option)} disabled={!option.readable}>
                {option.label}
              </option>
            ))}
          </select>
        </label>
      ))}
      {unreadable.map((option) => (
        <div key={valueOf(option)} className="row wrap">
          <p className={`hint ${styles.name}`}>{option.label} · 글자를 읽지 못한 파일이에요</p>
          {/* 확인 화면이 생기면 잇는다. 공고 안 버전에는 두지 않는다. */}
          {option.source === "DOCUMENT_VERSION" && (
            <button type="button" className="btn sm" disabled>
              직접 고르기
            </button>
          )}
        </div>
      ))}
      <p className="hint">
        직접 고른 내용은 그 문서를 대표(베이스)로 정했을 때만 추천 점수에 들어가요.
      </p>
      <p className="hint">
        하나 이상 골라 주세요.{" "}
        {again
          ? "저장된 결과가 있어도 새로 분석하고 횟수 1번을 써요."
          : "같은 공고와 같은 문서 버전으로 분석한 결과가 있으면 저장된 결과를 보여 주고 횟수를 쓰지 않아요."}
      </p>
      {remaining === 0 && <p className="note">오늘 횟수를 다 썼어요. 자정에 다시 채워져요.</p>}
      {changed && (
        <p className="note" role="alert">
          고른 문서가 바뀌었어요. 다시 골라 주세요.
        </p>
      )}
      {pending && (
        <p className="hint" role="status">
          분석을 요청했어요. 창을 닫아도 계속돼요.
        </p>
      )}
      {error && (
        <p className="note" role="alert">
          {error.message}
        </p>
      )}
      <div className={`row ${styles.actions}`}>
        <button type="button" className="btn" onClick={onClose}>
          {pending ? "닫기" : "취소"}
        </button>
        <button
          ref={submit}
          type="submit"
          className="btn primary"
          // 저장된 결과는 횟수를 쓰지 않으므로, 꼭 새로 분석할 때만 막는다.
          disabled={none || pending || (again && remaining === 0)}
        >
          분석하기
        </button>
      </div>
    </form>
  );
}

function documentsOf(picked: Picked): AnalysisStart["documents"] {
  const selection = (value: string) => {
    if (!value) return null;
    const [source, versionId] = value.split(":");
    return { source: source as DocumentSelection["source"], versionId: Number(versionId) };
  };
  return {
    RESUME: selection(picked.RESUME),
    PORTFOLIO: selection(picked.PORTFOLIO),
    COVER_LETTER: selection(picked.COVER_LETTER),
  };
}

/** 지금 목록에 있고 읽을 수 있는 것만 남긴다. */
function available({ choices }: AnalysisOptions, picked: Picked): Picked {
  const keep = (type: DocType) =>
    choices[type].some((option) => option.readable && valueOf(option) === picked[type])
      ? picked[type]
      : "";
  return {
    RESUME: keep("RESUME"),
    PORTFOLIO: keep("PORTFOLIO"),
    COVER_LETTER: keep("COVER_LETTER"),
  };
}

function defaultValues({ defaults }: AnalysisOptions): Picked {
  const value = (option: DocumentOption | null) => (option ? valueOf(option) : "");
  return {
    RESUME: value(defaults.RESUME),
    PORTFOLIO: value(defaults.PORTFOLIO),
    COVER_LETTER: value(defaults.COVER_LETTER),
  };
}
