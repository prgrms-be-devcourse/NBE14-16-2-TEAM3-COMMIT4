"use client";

import { useQuery } from "@tanstack/react-query";
import Link from "next/link";
import { useState } from "react";

import { DOC_TYPE_NAMES } from "../../analyses/_lib/format";
import { DdayBadge } from "../../jobs/_components/dday-badge";
import { LoadFailed, Loading } from "../../jobs/_components/load-state";
import { retryServerError } from "../../jobs/_lib/api";
import { APPLICATION_STATUSES } from "../../jobs/_lib/format";
import type { ApplicationStatus } from "../../jobs/_lib/types";
import { type ApplicationSummary, DOC_TYPES, fetchBoard, STATUS_ORDER } from "../_lib/api";
import styles from "./applications.module.css";
import { NoApplications } from "./no-applications";
import { StatusSelect } from "./status-select";
import type { StatusChange } from "./use-status-change";

export function Board({ statusChange }: { statusChange: StatusChange }) {
  const [dragged, setDragged] = useState<ApplicationSummary | null>(null);
  const [over, setOver] = useState<ApplicationStatus | null>(null);
  // 지원이 바뀌면 보드와 목록을 함께 새로 받도록 키를 "applications"로 시작한다.
  const board = useQuery({
    queryKey: ["applications", "board"],
    queryFn: ({ signal }) => fetchBoard(signal),
    retry: retryServerError,
    staleTime: 0,
  });

  if (!board.data) {
    return board.error ? <LoadFailed error={board.error} onRetry={board.refetch} /> : <Loading />;
  }

  // 옮긴 카드가 서버가 주는 순서(최근에 담은 순)의 자리에 들어가게 다시 늘어놓는다.
  const applications = STATUS_ORDER.flatMap((status) => board.data[status]).sort(
    (a, b) => b.id - a.id,
  );
  if (applications.length === 0) return <NoApplications />;
  const now = new Date();

  function endDrag() {
    setDragged(null);
    setOver(null);
  }

  return (
    <div
      className="board"
      onDragLeave={(event) => {
        if (!event.currentTarget.contains(event.relatedTarget as Node | null)) setOver(null);
      }}
    >
      {STATUS_ORDER.map((status) => {
        const { name, tone } = APPLICATION_STATUSES[status];
        const cards = applications.filter(
          (application) => statusChange.statusOf(application) === status,
        );
        return (
          <section
            key={status}
            className={status === over ? "board-col is-over" : "board-col"}
            aria-label={`${name} ${cards.length}건`}
            onDragOver={(event) => {
              if (!dragged) return;
              event.preventDefault();
              setOver(status);
            }}
            onDrop={(event) => {
              if (!dragged) return;
              event.preventDefault();
              // 옮긴 카드는 지워지고 다시 그려져 `dragend`가 오지 않을 수 있다.
              endDrag();
              statusChange.change(dragged, status);
            }}
          >
            <div className="row between">
              <span className={`status ${tone}`}>{name}</span>
              <b>{cards.length}</b>
            </div>
            {cards.map((application) => (
              <BoardCard
                key={application.id}
                application={application}
                now={now}
                statusChange={statusChange}
                dragging={application.id === dragged?.id}
                onDragStart={() => setDragged(application)}
                onDragEnd={endDrag}
              />
            ))}
            {cards.length === 0 && <div className={`hint ${styles.drop}`}>여기로 끌어 놓기</div>}
          </section>
        );
      })}
    </div>
  );
}

function BoardCard({
  application,
  now,
  statusChange,
  dragging,
  onDragStart,
  onDragEnd,
}: {
  application: ApplicationSummary;
  now: Date;
  statusChange: StatusChange;
  dragging: boolean;
  onDragStart: () => void;
  onDragEnd: () => void;
}) {
  const { id, posting, documents } = application;
  const attached = DOC_TYPES.filter((type) => documents[type]);
  return (
    <div
      className={`board-card ${dragging ? "is-dragging" : ""} ${styles.card}`}
      draggable={!statusChange.isPending(application)}
      onDragStart={(event) => {
        // Firefox 는 데이터를 담아야 끌기를 시작한다.
        event.dataTransfer.setData("text/plain", String(id));
        onDragStart();
      }}
      onDragEnd={onDragEnd}
    >
      <Link href={`/applications/${id}`} draggable={false}>
        <b>{posting.companyName}</b>
        <div className="text-sub">{posting.title}</div>
      </Link>
      <div className="row">
        <DdayBadge posting={posting} now={now} />
      </div>
      {attached.length > 0 ? (
        <div className="tags">
          {attached.map((type) => (
            <span key={type} className="tag">
              {DOC_TYPE_NAMES[type]}
            </span>
          ))}
        </div>
      ) : (
        <span className="hint">붙인 문서 없음</span>
      )}
      <StatusSelect application={application} statusChange={statusChange} />
    </div>
  );
}
