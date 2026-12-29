"use client";

import { useQuery } from "@tanstack/react-query";
import Link from "next/link";
import { useSearchParams } from "next/navigation";
import { useEffect, useState } from "react";

import { PageHead } from "@/components/page-head";
import { useSession } from "@/lib/auth/session";

import { SCHEDULE_KINDS } from "../../applications/_lib/format";
import { LoadFailed, Loading } from "../../jobs/_components/load-state";
import { CareerNeeded } from "../../jobs/_components/recommended-notice";
import { retryServerError } from "../../jobs/_lib/api";
import { deadlineDate, kstDate } from "../../jobs/_lib/format";
import { type CalendarEvent, type CalendarLayer, fetchCalendar } from "../_lib/api";
import { isDate, monthGrid, monthStart } from "../_lib/dates";
import styles from "./calendar.module.css";

const LAYERS: { layer: CalendarLayer; name: string }[] = [
  { layer: "MY", name: "내 일정" },
  { layer: "RECOMMENDED", name: "추천 공고" },
  { layer: "ALL", name: "전체 공고" },
];

const CELL_LIMIT = 3;

/** 마감을 층마다 어떻게 보일지. 전체 공고는 칸에서 색 띠 없이 흐리게 보인다. */
const DEADLINES: Record<CalendarLayer, { badge: string; tone: string; name: string }> = {
  MY: { badge: "마감", tone: "tone-danger", name: "담은 공고 마감" },
  RECOMMENDED: { badge: "추천", tone: "tone-warning", name: "추천 공고 마감" },
  ALL: { badge: "마감", tone: "tone-accent", name: "전체 공고 마감" },
};

function display(event: CalendarEvent) {
  const { startTime, endTime, scheduleKind, title, layer } = event;
  if (scheduleKind) {
    const { name, tone } = SCHEDULE_KINDS[scheduleKind];
    const time = startTime ? [startTime, endTime].filter(Boolean).join("~") : "시간 미정";
    const text = startTime ? `${startTime} ${title}` : title;
    return { badge: name, tone, className: tone, text, detail: time };
  }
  const { badge, tone, name } = DEADLINES[layer];
  return {
    badge,
    tone,
    className: layer === "ALL" ? "is-public" : tone,
    text: title,
    detail: name,
  };
}

const hrefOf = ({ applicationId, postingId }: CalendarEvent) =>
  applicationId === null ? `/jobs/${postingId}` : `/applications/${applicationId}`;

export function Calendar() {
  const { user } = useSession();
  // 회원이 바뀌면 새로 그려 앞사람이 보던 달과 층을 남기지 않는다.
  return user && <MonthView key={user.id} careerFilled={user.careerProfileFilled} />;
}

function MonthView({ careerFilled }: { careerFilled: boolean }) {
  const today = kstDate(new Date());
  const asked = useSearchParams().get("date");
  // 보는 달은 고른 날이 든 달이다.
  const [selected, setSelected] = useState(asked && isDate(asked) ? asked : today);
  // Next 는 캘린더를 지우지 않고 숨겨 두어 처음 값만으로는 다시 들어온 날짜를 놓친다.
  const [followed, setFollowed] = useState(asked);
  if (asked !== followed) {
    setFollowed(asked);
    if (asked && isDate(asked)) setSelected(asked);
  }
  // 한 번 쓴 날짜는 주소에서 지워, 뒤로 돌아왔을 때 그 사이에 고른 날이 바뀌지 않게 한다.
  useEffect(() => {
    if (asked) window.history.replaceState(null, "", window.location.pathname);
  }, [asked]);
  const [on, setOn] = useState<Record<CalendarLayer, boolean>>({
    MY: true,
    RECOMMENDED: true,
    ALL: false,
  });
  const layers = LAYERS.map(({ layer }) => layer).filter((layer) => on[layer]);
  const month = selected.slice(0, 7);
  const days = monthGrid(selected);
  const from = days[0];
  const to = days[days.length - 1];
  const calendar = useQuery({
    queryKey: ["calendar", from, to, layers],
    queryFn: ({ signal }) => fetchCalendar(from, to, layers, signal),
    enabled: layers.length > 0,
    retry: retryServerError,
    staleTime: 0,
  });
  // 모두 끄면 부르지 않는 빈 달력이다. 그 밖에 답이 아직 없으면 일정이 없다고 말하지 않는다.
  const answer = layers.length ? calendar.data?.events : [];
  const events = answer ?? [];
  const eventsOn = (date: string) => events.filter((event) => event.date === date);
  const dayEvents = eventsOn(selected);

  return (
    <>
      <PageHead
        title="캘린더"
        description="내 일정, 내 서류와 맞는 추천 공고, 전체 공고의 마감을 골라서 봐요."
      />
      <div className={`grid calendar-layout ${styles.layout}`}>
        <section className={`card ${styles.month}`} aria-label="달력">
          <div className={`row between wrap ${styles.toolbar}`}>
            <div className="row">
              <button
                type="button"
                className="btn sm"
                aria-label="이전 달"
                onClick={() => setSelected(monthStart(selected, -1))}
              >
                ‹
              </button>
              <h2 className={styles.title}>
                {Number(month.slice(0, 4))}년 {Number(month.slice(5))}월
              </h2>
              <button
                type="button"
                className="btn sm"
                aria-label="다음 달"
                onClick={() => setSelected(monthStart(selected, 1))}
              >
                ›
              </button>
              <button type="button" className="btn sm" onClick={() => setSelected(today)}>
                오늘
              </button>
            </div>
            <div className="row wrap">
              {LAYERS.map(({ layer, name }) => (
                <div key={layer} className={`row ${styles.layer}`}>
                  <span>{name}</span>
                  <button
                    type="button"
                    className={on[layer] ? "switch is-on" : "switch"}
                    role="switch"
                    aria-checked={on[layer]}
                    aria-label={name}
                    onClick={() => setOn({ ...on, [layer]: !on[layer] })}
                  />
                </div>
              ))}
            </div>
          </div>
          {!careerFilled && on.RECOMMENDED && <CareerNeeded />}
          {!answer && calendar.error && (
            <LoadFailed error={calendar.error} onRetry={calendar.refetch} />
          )}
          <div className="calendar">
            {[..."일월화수목금토"].map((weekday) => (
              <div key={weekday} className="weekday">
                {weekday}
              </div>
            ))}
            {days.map((date) => {
              const cellEvents = eventsOn(date);
              const count = cellEvents.length;
              const classes = [
                "day",
                styles.day,
                !date.startsWith(month) && "is-outside",
                date === today && "is-today",
                date === selected && "is-selected",
              ];
              return (
                <div key={date} className={classes.filter(Boolean).join(" ")}>
                  <button
                    type="button"
                    className={styles.pick}
                    aria-label={`${deadlineDate(date)}${count ? `, 일정 ${count}개` : ""}`}
                    aria-pressed={date === selected}
                    aria-current={date === today ? "date" : undefined}
                    onClick={() => setSelected(date)}
                  >
                    <span className="day-num">{Number(date.slice(8))}</span>
                  </button>
                  {cellEvents.slice(0, CELL_LIMIT).map((event, index) => {
                    const { className, text, detail } = display(event);
                    return (
                      <Link
                        key={index}
                        href={hrefOf(event)}
                        className={`event ${className} ${styles.item}`}
                        // 마감은 색으로만 구분되므로 이름에 무슨 마감인지 넣는다.
                        aria-label={event.type === "DEADLINE" ? `${text}, ${detail}` : undefined}
                      >
                        {text}
                      </Link>
                    );
                  })}
                  {count > CELL_LIMIT && <span className="hint">+{count - CELL_LIMIT}개</span>}
                </div>
              );
            })}
          </div>
        </section>
        <section className="card" aria-labelledby="calendar-day">
          <h2 id="calendar-day">{deadlineDate(selected)}</h2>
          {answer ? (
            <p className="text-sub">
              {dayEvents.length ? `일정 ${dayEvents.length}개` : "일정이 없어요"}
            </p>
          ) : (
            !calendar.error && <Loading />
          )}
          <div className={styles.list}>
            {dayEvents.map((event, index) => {
              const { badge, tone, detail } = display(event);
              return (
                <Link key={index} className="list-row" href={hrefOf(event)}>
                  <span className={`status ${tone}`}>{badge}</span>
                  <div className="grow">
                    <b>{event.title}</b>
                    <div className="text-sub">
                      {detail}, {event.applicationId === null ? "공고 보기" : "지원 상세 보기"}
                    </div>
                  </div>
                  {event.hasOverlap && <span className="tag is-missing">시간 겹침</span>}
                </Link>
              );
            })}
          </div>
          <p className="hint">일정은 지원 상세의 진행 단계에서 추가하고 고쳐요.</p>
        </section>
      </div>
    </>
  );
}
