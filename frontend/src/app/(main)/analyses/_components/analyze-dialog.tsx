"use client";

import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import Link from "next/link";
import { useRouter } from "next/navigation";
import { useCallback, useEffect, useEffectEvent, useState } from "react";

import { Dialog } from "@/components/dialog";
import { ApiError } from "@/lib/api/client";

import { LoadFailed, Loading } from "../../jobs/_components/load-state";
import { fetchPosting, retryServerError } from "../../jobs/_lib/api";
import type { PostingDetail } from "../../jobs/_lib/types";
import { sourceLink } from "../../jobs/[id]/source-link";
import {
  consentToAi,
  fetchAnalysisOptions,
  fetchCurrentAnalysis,
  startAnalysis,
} from "../_lib/api";
import type {
  AnalysisCurrent,
  AnalysisOptions,
  AnalysisStart,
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

// 동의 창의 문구. 오너가 정하면 여기만 고친다.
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

type Start = {
  /** 시작을 알린 시각. 창을 다시 열어 이어 보는 분석은 모르므로 null */
  startedAt: string | null;
};

/** 맞춤 서류 분석 창. 닫으면 묻기를 멈추고, 다시 열면 상태를 읽어 이어 보여 준다. */
export function AnalyzeDialog({
  postingId,
  applicationId,
  onClose,
}: {
  postingId: number;
  applicationId?: number;
  onClose: () => void;
}) {
  const router = useRouter();
  const client = useQueryClient();
  const [waiting, setWaiting] = useState<Start | null>(null);
  const [picked, setPicked] = useState<Picked | null>(null);
  /** 동의를 받으면 보낼 요청 */
  const [asking, setAsking] = useState<AnalysisStart | null>(null);

  const isMine = (data: AnalysisCurrent | undefined) =>
    data?.status === "PENDING" && data.postingId === postingId;

  // 목록 화면의 `useCurrentAnalysis`는 못 읽으면 없는 것으로 보므로, 기다릴 때는 직접 읽는다.
  const current = useQuery({
    queryKey: CURRENT,
    queryFn: ({ signal }) => fetchCurrentAnalysis(signal),
    retry: false,
    staleTime: 0,
    refetchOnMount: "always",
    refetchInterval: (query) => (waiting && isMine(query.state.data) ? POLL_MS : false),
  });
  // 남은 횟수와 동의 여부가 옛것이면 안 되므로 받아 둔 값을 남기지 않는다.
  const options = useQuery({
    queryKey: ["analysis-options", postingId, applicationId ?? null],
    queryFn: ({ signal }) => fetchAnalysisOptions(postingId, applicationId, signal),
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
  const outcome = waiting ? outcomeOf(current.data, postingId, waiting) : null;

  const refresh = useCallback(
    (keys: string[]) => keys.forEach((key) => client.invalidateQueries({ queryKey: [key] })),
    [client],
  );
  // 창을 닫아 둔 사이에 분석이 끝났을 수 있다.
  useEffect(() => refresh(["analyses", "ai-usage"]), [refresh]);

  const finished = outcome?.analysisId;
  const failed = outcome !== null && finished === null;
  const showResult = useEffectEvent((analysisId: number) => {
    onClose();
    router.push(`/analyses/${analysisId}`);
  });
  useEffect(() => {
    if (!failed && finished === undefined) return;
    refresh(["analysis-current", "analyses", "ai-usage"]);
    if (typeof finished === "number") showResult(finished);
  }, [failed, finished, refresh]);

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

  const start = useMutation({
    mutationFn: async ({ request, consent }: { request: AnalysisStart; consent: boolean }) => {
      if (consent) {
        await consentToAi();
        // 여기부터의 실패는 고르기 화면에서 알린다.
        setAsking(null);
        options.refetch();
      }
      return startAnalysis(request);
    },
  });

  // 창을 닫은 뒤에 온 답으로는 화면을 옮기지 않으려고 `mutate`에 넘긴다.
  function send(request: AnalysisStart, consent = false) {
    start.mutate(
      { request, consent },
      {
        onSuccess: (started) => {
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

  function body() {
    if (failed) {
      return (
        <Failed
          onClose={onClose}
          onRetry={() => {
            setWaiting(null);
            start.reset();
            options.refetch();
          }}
        />
      );
    }
    if (latest?.status === "PENDING" && latest.postingId !== postingId) {
      return <OtherPosting postingId={latest.postingId} onClose={onClose} />;
    }
    if (waiting) {
      const percent = finished ? 100 : (current.data?.progressPercent ?? 0);
      return <Progress percent={percent} onClose={onClose} />;
    }
    if (!current.isFetchedAfterMount) {
      return <Loading />;
    }
    const notReady = [start.error, options.error].find(isNotReady);
    if (notReady) {
      return <NotReady message={notReady.message} posting={posting.data} onClose={onClose} />;
    }
    if (!options.data) {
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
            setAsking(null);
            start.reset();
          }}
          onAgree={() => send(asking, true)}
        />
      );
    }
    const values = picked ?? defaultValues(options.data);
    return (
      <ChooseForm
        options={options.data}
        posting={posting.data}
        picked={values}
        onPick={setPicked}
        error={start.error}
        pending={start.isPending}
        onClose={onClose}
        onSubmit={() => {
          const request = { postingId, documents: documentsOf(values) };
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

/** 기다리던 분석이 끝났으면 결과의 id, 실패했으면 id 가 null. 아직이면 null 을 돌려준다. */
function outcomeOf(data: AnalysisCurrent | undefined, postingId: number, { startedAt }: Start) {
  if (data === undefined || data?.status === "PENDING") return null;
  const mine =
    data !== null &&
    data.postingId === postingId &&
    // 기록 없이 끝나면 그 앞의 결과가 온다.
    (startedAt === null || Date.parse(data.finishedAt ?? "") >= Date.parse(startedAt));
  return { analysisId: mine ? data.analysisId : null };
}

function Progress({ percent, onClose }: { percent: number; onClose: () => void }) {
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
      <p className="hint">창을 닫아도 분석은 계속돼요.</p>
      <div className={`row ${styles.actions}`}>
        <button type="button" className="btn" onClick={onClose}>
          닫기
        </button>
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
  return (
    <div className="col">
      <p className="text-sub">{CONSENT.body}</p>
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
  onSubmit,
}: {
  options: AnalysisOptions;
  posting?: PostingDetail;
  picked: Picked;
  onPick: (picked: Picked) => void;
  error: Error | null;
  pending: boolean;
  onClose: () => void;
  onSubmit: () => void;
}) {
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
        // '직접 고르기' 버튼은 확인 화면을 어떻게 둘지 정해지면 여기에 붙인다.
        <p key={valueOf(option)} className="hint">
          {option.label} · 글자를 읽지 못한 파일이에요
        </p>
      ))}
      <p className="hint">
        직접 고른 내용은 그 문서를 대표(베이스)로 정했을 때만 추천 점수에 들어가요.
      </p>
      <p className="hint">
        하나 이상 골라 주세요. 같은 공고와 같은 문서 버전으로 분석한 결과가 있으면 저장된 결과를
        보여 주고 횟수를 쓰지 않아요.
      </p>
      {remaining === 0 && <p className="note">오늘 횟수를 다 썼어요. 자정에 다시 채워져요.</p>}
      {error && (
        <p className="note" role="alert">
          {error.message}
        </p>
      )}
      <div className={`row ${styles.actions}`}>
        <button type="button" className="btn" onClick={onClose}>
          취소
        </button>
        <button type="submit" className="btn primary" disabled={none || pending || remaining === 0}>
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

function defaultValues({ defaults }: AnalysisOptions): Picked {
  const value = (option: DocumentOption | null) => (option ? valueOf(option) : "");
  return {
    RESUME: value(defaults.RESUME),
    PORTFOLIO: value(defaults.PORTFOLIO),
    COVER_LETTER: value(defaults.COVER_LETTER),
  };
}
