import { useState } from "react";

import { analyzedAt } from "../../analyses/_lib/format";
import { APPLICATION_STATUSES, deadlineDate } from "../../jobs/_lib/format";
import type { ApplicationStatus } from "../../jobs/_lib/types";
import { ScheduleDialog } from "../_components/schedule-dialog";
import { StatusConfirm } from "../_components/status-confirm";
import { StatusSelect } from "../_components/status-select";
import { type StatusTarget, useStatusChange } from "../_components/use-status-change";
import type { ApplicationDetail, Schedule } from "../_lib/api";
import { SCHEDULE_KINDS } from "../_lib/format";
import styles from "./application-detail.module.css";

/** 버튼 하나로 넘어갈 다음 상태. 끝난 상태에는 없다. */
const NEXT_STATUS: Partial<Record<ApplicationStatus, ApplicationStatus>> = {
  PREPARING: "APPLIED",
  APPLIED: "DOC_PASSED",
  DOC_PASSED: "INTERVIEW",
  INTERVIEW: "FINAL_PASSED",
};

/** 진행 단계: 상태를 바꾼 때, 그때 낸 문서와 일정. 현재 상태 줄에서 상태를 바꾼다. */
export function Timeline({
  application,
  userId,
}: {
  application: ApplicationDetail;
  userId: number;
}) {
  const statusChange = useStatusChange();
  const [editing, setEditing] = useState<{
    status: ApplicationStatus;
    schedule?: Schedule;
  } | null>(null);
  const { id, status, posting, documents } = application;
  const target: StatusTarget = {
    id,
    status,
    posting: { id: posting.id, companyName: posting.company.name },
    documents,
  };
  const next = NEXT_STATUS[status];

  return (
    <section className="card" aria-label="진행 단계">
      <h2 className={styles.title}>진행 단계</h2>
      <div className="timeline" role="list">
        {application.timeline.map((step) => {
          const { name, tone } = APPLICATION_STATUSES[step.status];
          return (
            <div key={step.historyId} className={tone} role="listitem">
              <div className="row between wrap">
                <div>
                  <b>{name}</b>
                  <div className="text-sub">{analyzedAt(step.changedAt)}</div>
                </div>
                {step.isCurrent && (
                  <div className={`row wrap ${styles.actions}`}>
                    <button type="button" className="btn sm" onClick={() => setEditing({ status })}>
                      일정 추가
                    </button>
                    {next && (
                      <button
                        type="button"
                        className="btn sm primary"
                        disabled={statusChange.isPending(target)}
                        onClick={() => statusChange.change(target, next)}
                      >
                        &apos;{APPLICATION_STATUSES[next].name}&apos;(으)로 바꾸기
                      </button>
                    )}
                    <StatusSelect application={target} statusChange={statusChange} />
                  </div>
                )}
              </div>
              {step.submittedDocuments.map(({ docType, label, fileName }) => (
                <div key={docType} className="text-sub">
                  낸 문서: {label} ({fileName})
                </div>
              ))}
              {step.schedules.map((schedule) => (
                <ScheduleRow
                  key={schedule.id}
                  schedule={schedule}
                  onClick={() => setEditing({ status: step.status, schedule })}
                />
              ))}
            </div>
          );
        })}
      </div>
      <StatusConfirm statusChange={statusChange} />
      {editing && (
        <ScheduleDialog
          applications={[
            {
              id,
              status: editing.status,
              posting: { companyName: posting.company.name, title: posting.title },
            },
          ]}
          userId={userId}
          schedule={editing.schedule}
          onClose={() => setEditing(null)}
        />
      )}
    </section>
  );
}

function ScheduleRow({ schedule, onClick }: { schedule: Schedule; onClick: () => void }) {
  const { kind, title, date, startTime, endTime, hasOverlap } = schedule;
  const { name, tone } = SCHEDULE_KINDS[kind];
  return (
    <button type="button" className="sched-row" title="일정 고치기" onClick={onClick}>
      <span className={`status ${tone}`}>{name}</span>
      <b className={`grow ${styles.scheduleTitle}`}>{title}</b>
      <span className="text-sub">
        {deadlineDate(date)} {startTime ?? "시간 미정"}
        {endTime && `~${endTime}`}
      </span>
      {hasOverlap && <span className="tag is-missing">시간 겹침</span>}
    </button>
  );
}
