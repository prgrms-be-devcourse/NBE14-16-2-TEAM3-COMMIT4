import Link from "next/link";

import { deadlineDate } from "../jobs/_lib/format";
import type { Day } from "./api";
import styles from "./home.module.css";

export function Week({ week }: { week: Day[] }) {
  return (
    <section className="card" aria-labelledby="home-week">
      <div className={`row between ${styles.head}`}>
        <h2 id="home-week">다가오는 7일</h2>
        <Link href="/calendar" className="btn sm">
          달력 보기
        </Link>
      </div>
      <div className="week">
        {week.map(({ date, isToday, isWeekend, items, moreCount }) => {
          const classes = ["week-day", isToday && "is-now", isWeekend && "is-weekend"];
          return (
            <Link
              key={date}
              href={`/calendar?date=${date}`}
              className={classes.filter(Boolean).join(" ")}
              aria-label={`${deadlineDate(date)}, 일정 ${items.length + moreCount}개`}
            >
              <span className="week-day-head">
                <small>{isToday ? "오늘" : "일월화수목금토"[new Date(date).getUTCDay()]}</small>
                <b>{Number(date.slice(8))}</b>
              </span>
              {items.map(({ type, startTime, title }, index) => (
                <span
                  key={index}
                  className={`event ${type === "DEADLINE" ? "tone-danger" : "tone-accent"}`}
                >
                  <span className={styles.itemText}>
                    {startTime ? `${startTime} ${title}` : title}
                  </span>
                </span>
              ))}
              {moreCount > 0 && <span className="hint">+{moreCount}개</span>}
            </Link>
          );
        })}
      </div>
    </section>
  );
}
