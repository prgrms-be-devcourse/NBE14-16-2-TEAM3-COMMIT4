"use client";

import { keepPreviousData, useInfiniteQuery } from "@tanstack/react-query";
import Link from "next/link";
import { useState } from "react";

import { EmptyState } from "@/components/empty-state";

import { analyzedAt, DOC_TYPE_NAMES } from "../../analyses/_lib/format";
import { DdayBadge } from "../../jobs/_components/dday-badge";
import { LoadFailed, Loading } from "../../jobs/_components/load-state";
import { retryServerError } from "../../jobs/_lib/api";
import { APPLICATION_STATUSES } from "../../jobs/_lib/format";
import type { ApplicationStatus } from "../../jobs/_lib/types";
import { type ApplicationSummary, DOC_TYPES, fetchApplications, STATUS_ORDER } from "../_lib/api";
import styles from "./applications.module.css";
import { NoApplications } from "./no-applications";
import { StatusSelect } from "./status-select";
import type { StatusChange } from "./use-status-change";

export function ApplicationRows({
  status,
  onStatusChange,
  statusChange,
}: {
  status: ApplicationStatus | null;
  onStatusChange: (status: ApplicationStatus | null) => void;
  statusChange: StatusChange;
}) {
  const list = useInfiniteQuery({
    queryKey: ["applications", "list", status],
    queryFn: ({ pageParam, signal }) => fetchApplications(status, pageParam, signal),
    initialPageParam: "",
    getNextPageParam: (page) => page.nextCursor,
    // 필터의 개수는 고른 상태와 상관없어서, 새 상태의 답을 기다리는 동안에도 앞의 것을 보여 준다.
    placeholderData: keepPreviousData,
    retry: retryServerError,
    staleTime: 0,
  });
  // 다른 상태를 못 읽어도 개수는 마지막으로 받은 것을 둔다.
  const received = list.data?.pages.at(-1)?.countsByStatus;
  const [counts, setCounts] = useState(received);
  if (received && received !== counts) setCounts(received);
  const total = counts && STATUS_ORDER.reduce((sum, each) => sum + counts[each], 0);

  if (total === 0 && !list.isPlaceholderData) return <NoApplications />;

  return (
    <>
      <div className={`segmented ${styles.filter}`}>
        {[null, ...STATUS_ORDER].map((each) => (
          <button
            key={each ?? "ALL"}
            type="button"
            className={each === status ? "is-on" : undefined}
            aria-pressed={each === status}
            onClick={() => onStatusChange(each)}
          >
            {each ? APPLICATION_STATUSES[each].name : "전체"} {each ? counts?.[each] : total}
          </button>
        ))}
      </div>
      {results()}
    </>
  );

  function results() {
    // 새 상태의 답을 기다리는 동안 들고 있는 것은 이전 상태의 결과다.
    if (!list.data || list.isPlaceholderData) {
      return list.error ? <LoadFailed error={list.error} onRetry={list.refetch} /> : <Loading />;
    }

    const items = list.data.pages.flatMap((page) => page.items);
    const now = new Date();

    return (
      <>
        <div className="card">
          {items.map((application) => (
            <Row
              key={application.id}
              application={application}
              now={now}
              statusChange={statusChange}
            />
          ))}
          {items.length === 0 && status && (
            <EmptyState
              title={`'${APPLICATION_STATUSES[status].name}' 상태인 지원이 없어요`}
              description="다른 상태를 골라 보세요."
            />
          )}
        </div>
        {list.hasNextPage && (
          <div className="more">
            {/* 실패하면 받은 목록은 두고 같은 자리에서 다시 부른다. 목록을 다시 읽는 중에 누르면
                그 읽기가 취소되므로 막는다. */}
            <button
              type="button"
              className="btn"
              disabled={list.isFetching}
              onClick={() => list.fetchNextPage()}
            >
              {list.isFetchNextPageError ? "다시 시도" : "더 보기"}
            </button>
          </div>
        )}
      </>
    );
  }
}

function Row({
  application,
  now,
  statusChange,
}: {
  application: ApplicationSummary;
  now: Date;
  statusChange: StatusChange;
}) {
  const { id, posting, documents, createdAt } = application;
  const { name, tone } = APPLICATION_STATUSES[statusChange.statusOf(application)];
  return (
    <div className="list-row wrap">
      <Link href={`/applications/${id}`} className={`grow ${styles.info}`}>
        <b>
          {posting.companyName} · {posting.title}
        </b>
        <div className="text-sub">
          {DOC_TYPES.map((type) => {
            const document = documents[type];
            const attached = document ? `${document.documentName} ${document.label}` : "없음";
            return `${DOC_TYPE_NAMES[type]}: ${attached}`;
          }).join(" · ")}
        </div>
        <div className="hint">{analyzedAt(createdAt)}에 담음</div>
      </Link>
      <DdayBadge posting={posting} now={now} />
      <span className={`status ${tone}`}>{name}</span>
      <StatusSelect application={application} statusChange={statusChange} />
    </div>
  );
}
