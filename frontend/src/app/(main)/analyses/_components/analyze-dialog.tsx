"use client";

import { useQuery } from "@tanstack/react-query";
import { useState } from "react";

import { Dialog } from "@/components/dialog";
import { ApiError } from "@/lib/api/client";

import { LoadFailed, Loading } from "../../jobs/_components/load-state";
import { fetchPosting, retryServerError } from "../../jobs/_lib/api";
import type { PostingDetail } from "../../jobs/_lib/types";
import { sourceLink } from "../../jobs/[id]/source-link";
import { fetchAnalysisOptions } from "../_lib/api";
import type { AnalysisOptions, DocType, DocumentOption } from "../_lib/types";
import styles from "./analyze-dialog.module.css";

const DOC_TYPES: [DocType, string][] = [
  ["RESUME", "이력서"],
  ["PORTFOLIO", "포트폴리오"],
  ["COVER_LETTER", "자기소개서"],
];

const valueOf = (option: DocumentOption) => `${option.source}:${option.versionId}`;

/** 맞춤 서류 분석 창. */
export function AnalyzeDialog({
  postingId,
  applicationId,
  onClose,
}: {
  postingId: number;
  applicationId?: number;
  onClose: () => void;
}) {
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

  function body() {
    if (options.data) {
      return <ChooseForm options={options.data} posting={posting.data} onClose={onClose} />;
    }
    if (!options.error) {
      return <Loading />;
    }
    if (isNotReady(options.error)) {
      return <NotReady message={options.error.message} posting={posting.data} onClose={onClose} />;
    }
    return <LoadFailed error={options.error} onRetry={options.refetch} />;
  }

  return (
    <Dialog open onClose={onClose} title="맞춤 서류 분석">
      {body()}
    </Dialog>
  );
}

function isNotReady(error: Error) {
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
  onClose,
}: {
  options: AnalysisOptions;
  posting?: PostingDetail;
  onClose: () => void;
}) {
  const [picked, setPicked] = useState(() => defaultValues(options));
  const { limit, remaining } = options.usage;
  const unreadable = DOC_TYPES.flatMap(([type]) => options.choices[type]).filter(
    (option) => !option.readable,
  );
  const none = Object.values(picked).every((value) => !value);

  return (
    <form className="col">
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
            onChange={(event) => setPicked({ ...picked, [type]: event.target.value })}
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
      <div className={`row ${styles.actions}`}>
        <button type="button" className="btn" onClick={onClose}>
          취소
        </button>
        <button type="submit" className="btn primary" disabled={none || remaining === 0}>
          분석하기
        </button>
      </div>
    </form>
  );
}

function defaultValues({ defaults }: AnalysisOptions): Record<DocType, string> {
  const value = (option: DocumentOption | null) => (option ? valueOf(option) : "");
  return {
    RESUME: value(defaults.RESUME),
    PORTFOLIO: value(defaults.PORTFOLIO),
    COVER_LETTER: value(defaults.COVER_LETTER),
  };
}
