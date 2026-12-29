import { useQuery } from "@tanstack/react-query";
import Link from "next/link";
import { useState } from "react";

import { EmptyState } from "@/components/empty-state";

import { DOC_TYPES, fetchApplications, STATUS_ORDER } from "../applications/_lib/api";
import { DdayBadge } from "../jobs/_components/dday-badge";
import { LoadFailed, Loading } from "../jobs/_components/load-state";
import { retryServerError } from "../jobs/_lib/api";
import { APPLICATION_STATUSES } from "../jobs/_lib/format";
import type { ApplicationStatus } from "../jobs/_lib/types";
import type { Home } from "./api";
import styles from "./home.module.css";

export function StatusSummary({ counts }: { counts: Home["statusCounts"] }) {
  const [selected, setSelected] = useState<ApplicationStatus | null>(null);
  const empty = STATUS_ORDER.every((status) => counts[status] === 0);

  return (
    <section className="card" aria-labelledby="home-status">
      <div className={`row between ${styles.head}`}>
        <h2 id="home-status">지원 현황</h2>
        <Link href="/applications" className="btn sm">
          보드 보기
        </Link>
      </div>
      {empty ? (
        <EmptyState
          title="아직 지원 내역이 없어요"
          description="공고를 담으면 준비 중으로 들어와요."
        >
          <Link href="/jobs" className="btn sm">
            공고 보러 가기
          </Link>
        </EmptyState>
      ) : (
        <>
          <div className="pipeline">
            {STATUS_ORDER.map((status) => {
              const { name, tone } = APPLICATION_STATUSES[status];
              const classes = [
                "pipeline-item",
                tone,
                status === selected && "is-on",
                counts[status] === 0 && "is-zero",
              ];
              return (
                <button
                  key={status}
                  type="button"
                  className={classes.filter(Boolean).join(" ")}
                  aria-pressed={status === selected}
                  onClick={() => setSelected(status === selected ? null : status)}
                >
                  <b>{counts[status]}</b>
                  <span>{name}</span>
                </button>
              );
            })}
          </div>
          <div className={styles.statusList} aria-live="polite">
            {selected ? (
              <StatusList status={selected} />
            ) : (
              <p className="text-sub">상태를 누르면 그 상태인 공고가 여기에 나와요.</p>
            )}
          </div>
        </>
      )}
    </section>
  );
}

function StatusList({ status }: { status: ApplicationStatus }) {
  const list = useQuery({
    // "list" 키는 지원 현황의 무한 목록이 써서 모양이 다르다.
    queryKey: ["applications", "home", status],
    queryFn: ({ signal }) => fetchApplications(status, "", signal),
    retry: retryServerError,
    staleTime: 0,
  });

  if (!list.data) {
    return list.error ? <LoadFailed error={list.error} onRetry={list.refetch} /> : <Loading />;
  }

  const { items, nextCursor } = list.data;
  const now = new Date();

  if (items.length === 0) {
    return (
      <p className="text-sub">
        &apos;{APPLICATION_STATUSES[status].name}&apos; 상태인 지원이 없어요.
      </p>
    );
  }

  return (
    <>
      {items.map(({ id, posting, documents }) => {
        const attached = DOC_TYPES.flatMap((type) => {
          const document = documents[type];
          return document ? [`${document.documentName} ${document.label}`] : [];
        });
        return (
          <div key={id} className="list-row">
            <Link href={`/applications/${id}`} className="grow">
              <b>{posting.companyName}</b>
              <div className="text-sub">
                {posting.title} · {attached.join(", ") || "붙인 문서 없음"}
              </div>
            </Link>
            <DdayBadge posting={posting} now={now} />
            <Link
              href={`/jobs/${posting.id}`}
              className="btn sm"
              aria-label={`${posting.companyName} 공고 보기`}
            >
              공고
            </Link>
          </div>
        );
      })}
      {nextCursor && (
        <div className="more">
          <Link href="/applications" className="btn sm">
            지원 현황에서 모두 보기
          </Link>
        </div>
      )}
    </>
  );
}
