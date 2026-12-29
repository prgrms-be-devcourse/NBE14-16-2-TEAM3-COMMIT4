import Link from "next/link";

import { EmptyState } from "@/components/empty-state";

import { SCHEDULE_KINDS } from "../applications/_lib/format";
import { DdayBadge } from "../jobs/_components/dday-badge";
import { deadlineDate } from "../jobs/_lib/format";
import type { UpcomingItem } from "./api";
import styles from "./home.module.css";

const DEADLINE = { name: "마감", tone: "tone-danger" };

export function Upcoming({ items }: { items: UpcomingItem[] }) {
  const now = new Date();

  return (
    <section className="card" aria-labelledby="home-upcoming">
      <h2 id="home-upcoming" className={styles.head}>
        다가오는 일정
      </h2>
      {items.map((item, index) => {
        const { title, date, startTime, applicationId, applied } = item;
        const { name, tone } =
          item.type === "SCHEDULE" ? SCHEDULE_KINDS[item.scheduleKind] : DEADLINE;
        return (
          <Link key={index} href={`/applications/${applicationId}`} className="list-row">
            <DdayBadge posting={{ deadline: date, status: null }} now={now} />
            <span className={`status ${tone}`}>{name}</span>
            <div className="grow">
              <b>{title}</b>
              <div className="text-sub">
                {deadlineDate(date)}
                {startTime && ` ${startTime}`}
              </div>
            </div>
            {applied && <span className="tag is-match">지원함</span>}
          </Link>
        );
      })}
      {items.length === 0 && (
        <EmptyState
          title="7일 안에 일정이 없어요"
          description="지원 상세에서 면접, 코딩 테스트 일정을 추가하면 담은 공고의 마감과 함께 보여 줘요."
        />
      )}
    </section>
  );
}
