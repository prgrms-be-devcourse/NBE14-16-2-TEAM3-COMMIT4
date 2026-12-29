"use client";

import { useQuery } from "@tanstack/react-query";
import Link from "next/link";
import { useState } from "react";

import { useOnboarding } from "@/app/_onboarding/onboarding";
import { PageHead } from "@/components/page-head";
import { useCloseOnBack } from "@/components/use-close-on-back";
import { type SessionUser, useSession } from "@/lib/auth/session";

import { UploadDialog } from "../documents/_components/upload-dialog";
import { LoadFailed, Loading } from "../jobs/_components/load-state";
import { retryServerError } from "../jobs/_lib/api";
import { fetchHome, type Home as HomeData } from "./api";
import { FirstSteps } from "./first-steps";
import styles from "./home.module.css";
import { Recommendations } from "./recommendations";
import { ScheduleRegister } from "./schedule-register";
import { StatusSummary } from "./status-summary";
import { Upcoming } from "./upcoming";
import { Week } from "./week";

const DAY_MS = 24 * 60 * 60 * 1000;

export function Home() {
  const { user } = useSession();
  return user && <HomeView key={user.id} user={user} />;
}

function headline({ nickname }: SessionUser, { isFirstVisit, headline, week }: HomeData) {
  if (isFirstVisit) return `${nickname}님, 시작해 볼까요`;
  const next = headline.nextItem;
  if (!next) return "7일 동안 비어 있어요";
  const serverToday = week[0].date;
  const days = (Date.parse(next.date) - Date.parse(serverToday)) / DAY_MS;
  const when = days === 0 ? "오늘" : days === 1 ? "내일" : `${days}일 뒤`;
  const time = next.startTime ? ` ${next.startTime}` : "";
  const deadline = next.type === "DEADLINE" ? " 마감" : "";
  return `${when}${time}, ${next.title}${deadline}`;
}

function Stats({ summary }: { summary: HomeData["summary"] }) {
  const stats = [
    { name: "준비 중인 공고", count: summary.preparingCount, href: "/applications" },
    { name: "진행 중인 지원", count: summary.inProgressCount, href: "/applications" },
    { name: "7일 안에 마감", count: summary.deadlineWithin7DaysCount, href: "/jobs" },
    { name: "7일 안의 일정", count: summary.schedulesWithin7DaysCount, href: "/calendar" },
  ];
  return (
    <div className="stat-row">
      {stats.map(({ name, count, href }) => (
        <Link key={name} href={href}>
          <span className="text-sub">{name}</span>
          <span className="stat-num">{count}</span>
        </Link>
      ))}
    </div>
  );
}

function HomeView({ user }: { user: SessionUser }) {
  const home = useQuery({
    queryKey: ["home"],
    queryFn: ({ signal }) => fetchHome(signal),
    retry: retryServerError,
    staleTime: 0,
  });
  const data = home.data;
  const [dialog, setDialog] = useState<"upload" | "schedule" | null>(null);
  const { start } = useOnboarding();
  const closeDialog = () => setDialog(null);
  useCloseOnBack(dialog === "upload", closeDialog);

  if (!data) {
    return (
      <>
        <PageHead title="홈" description="다가오는 일정과 지원 현황을 한곳에서 챙겨요." />
        {home.error ? <LoadFailed error={home.error} onRetry={home.refetch} /> : <Loading />}
      </>
    );
  }

  const { weekCount, todayCount } = data.headline;
  const noApplications = Object.values(data.statusCounts).every((count) => count === 0);

  return (
    <>
      <PageHead
        title={headline(user, data)}
        description={
          data.isFirstVisit
            ? "아래 순서대로 하면 일정과 지원을 한곳에서 챙길 수 있어요."
            : `${user.nickname}님, 오늘부터 7일 동안 챙길 일이 ${weekCount}개 있어요. 오늘은 ${todayCount}개예요.`
        }
      >
        {noApplications && (
          <span id="home-no-schedule" className="text-sub">
            공고를 담으면 일정을 등록할 수 있어요
          </span>
        )}
        <button
          type="button"
          className="btn"
          disabled={noApplications}
          aria-describedby={noApplications ? "home-no-schedule" : undefined}
          onClick={() => setDialog("schedule")}
        >
          일정 등록
        </button>
      </PageHead>
      <div className={styles.stack}>
        {data.onboarding.show && (
          <FirstSteps
            onboarding={data.onboarding}
            onUpload={() => setDialog("upload")}
            onCareer={start}
            onSchedule={() => setDialog("schedule")}
          />
        )}
        <Stats summary={data.summary} />
        <Week week={data.week} />
        <Upcoming items={data.upcoming} />
        <div className="grid grid-2">
          <StatusSummary counts={data.statusCounts} />
          <Recommendations recommendations={data.recommendations} />
        </div>
      </div>
      {dialog === "upload" && (
        <UploadDialog
          userId={user.id}
          storage={undefined}
          onClose={closeDialog}
          onUploaded={closeDialog}
        />
      )}
      {dialog === "schedule" && <ScheduleRegister userId={user.id} onClose={closeDialog} />}
    </>
  );
}
