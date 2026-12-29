import { useQuery } from "@tanstack/react-query";
import { Fragment, memo, type Ref, useState } from "react";

import { ApiError } from "@/lib/api/client";

import { LoadFailed, Loading } from "../../jobs/_components/load-state";
import { retryServerError } from "../../jobs/_lib/api";
import { compareVersions, type DiffLine, type DocumentVersion } from "../_lib/api";
import styles from "./document-detail.module.css";

/** 견줄 두 버전의 id */
export type Pair = { from: number; to: number };

/** 버전 비교. 고르지 않았으면 최신 버전을 바로 앞 버전과 견준다. */
export function VersionCompare({
  titleRef,
  documentId,
  versions,
  pair,
  onPair,
}: {
  titleRef: Ref<HTMLHeadingElement>;
  documentId: number;
  /** 최신 순 */
  versions: DocumentVersion[];
  pair: Pair | null;
  onPair: (pair: Pair) => void;
}) {
  const [onlyChanges, setOnlyChanges] = useState(true);
  // 고른 버전을 그사이 지웠으면 처음 값으로 돌아간다.
  const to = versions.find(({ id }) => id === pair?.to) ?? versions[0];
  const from =
    versions.find(({ id }) => id === pair?.from) ??
    versions.find(({ versionNo }) => versionNo < to.versionNo) ??
    versions[0];

  const choose = (side: keyof Pair, label: string, chosen: DocumentVersion) => (
    <select
      className="mini"
      aria-label={label}
      value={chosen.id}
      onChange={(event) => onPair({ from: from.id, to: to.id, [side]: Number(event.target.value) })}
    >
      {versions.map(({ id, versionNo }) => (
        <option key={id} value={id}>
          v{versionNo}
        </option>
      ))}
    </select>
  );

  return (
    <section className="card">
      <div className={`row between wrap ${styles.title}`}>
        <h2 ref={titleRef} tabIndex={-1}>
          버전 비교
        </h2>
        <div className="row wrap">
          {choose("from", "이전 버전", from)}
          <span className="text-sub">→</span>
          {choose("to", "새 버전", to)}
          <div className="segmented">
            {[true, false].map((changes) => (
              <button
                key={String(changes)}
                type="button"
                className={changes === onlyChanges ? "is-on" : undefined}
                aria-pressed={changes === onlyChanges}
                onClick={() => setOnlyChanges(changes)}
              >
                {changes ? "바뀐 곳만 보기" : "전체 보기"}
              </button>
            ))}
          </div>
        </div>
      </div>
      {versions.length < 2 ? (
        <p className="text-sub">버전이 두 개 이상이면 비교할 수 있어요.</p>
      ) : from === to ? (
        <p className="text-sub">서로 다른 버전을 골라 주세요.</p>
      ) : from.extractFailed || to.extractFailed ? (
        <p className="note">글자를 뽑지 못한 버전은 비교할 수 없어요.</p>
      ) : (
        <Diff
          documentId={documentId}
          from={from.id}
          to={to.id}
          fromNo={from.versionNo}
          toNo={to.versionNo}
          onlyChanges={onlyChanges}
        />
      )}
    </section>
  );
}

/** 긴 문서는 칸이 아주 많아서, 상세의 다른 것이 바뀔 때는 다시 그리지 않는다. */
const Diff = memo(function Diff({
  documentId,
  from,
  to,
  fromNo,
  toNo,
  onlyChanges,
}: Pair & {
  documentId: number;
  fromNo: number;
  toNo: number;
  onlyChanges: boolean;
}) {
  const compared = useQuery({
    queryKey: ["document-compare", documentId, from, to],
    queryFn: ({ signal }) => compareVersions(documentId, from, to, signal),
    retry: retryServerError,
    // 올린 파일은 바뀌지 않는다.
    staleTime: Infinity,
  });

  if (compared.error) {
    // 너무 긴 문서처럼 다시 불러도 같은 까닭이면 알리기만 한다.
    return compared.error instanceof ApiError && compared.error.status === 409 ? (
      <p className="note">{compared.error.message}</p>
    ) : (
      <LoadFailed error={compared.error} onRetry={compared.refetch} />
    );
  }
  if (!compared.data) return <Loading />;

  const changes = compared.data.lines.filter(({ type }) => type !== "SAME");
  return (
    <>
      <div className="diff">
        <div className="diff-head">v{fromNo}</div>
        <div className="diff-head">v{toNo}</div>
        {(onlyChanges ? changes : compared.data.lines).map((line, index) => (
          <DiffRow key={index} {...line} />
        ))}
      </div>
      {changes.length === 0 && <p className="text-sub">바뀐 곳이 없어요.</p>}
      <p className={`hint ${styles.hint}`}>
        더해진 글은 초록, 빠진 글은 빨강이에요. 글자만 비교해서 글꼴, 배치, 그림이 바뀐 것은 알 수
        없어요.
      </p>
    </>
  );
});

function DiffRow({ type, text }: DiffLine) {
  return (
    <Fragment>
      <div className={type === "REMOVED" ? "is-removed" : undefined}>
        {type === "REMOVED" && <span className={styles.spoken}>빠짐 </span>}
        {type !== "ADDED" && text}
      </div>
      <div className={type === "ADDED" ? "is-added" : undefined}>
        {type === "ADDED" && <span className={styles.spoken}>더함 </span>}
        {type !== "REMOVED" && text}
      </div>
    </Fragment>
  );
}
