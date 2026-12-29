"use client";

import Link from "next/link";

import { PageHead } from "@/components/page-head";

import { DdayBadge } from "../../jobs/_components/dday-badge";
import { APPLICATION_STATUSES, deadlineDate } from "../../jobs/_lib/format";
import type { ApplicationDetail } from "../_lib/api";
import { AnalysesCard } from "./analyses-card";
import styles from "./application-detail.module.css";
import { DeleteCard } from "./delete-card";
import { DocumentsCard } from "./documents-card";
import { Timeline } from "./timeline";

export function ApplicationDetailView({
  application,
  userId,
}: {
  application: ApplicationDetail;
  userId: number;
}) {
  const { posting, status } = application;
  const { name, tone } = APPLICATION_STATUSES[status];

  return (
    <>
      <PageHead title={posting.company.name} description={posting.title}>
        <Link href="/applications" className="btn">
          목록
        </Link>
        <Link href={`/jobs/${posting.id}`} className="btn">
          공고 보기
        </Link>
      </PageHead>
      <div className={`col ${styles.body}`}>
        <div className="card row wrap">
          <DdayBadge posting={posting} now={new Date()} />
          {posting.deadline && <b>{deadlineDate(posting.deadline)}</b>}
          {posting.sourceRemoved && <span className="tag is-missing">원문이 내려간 공고</span>}
          <span className="grow" />
          <span className={`status ${tone}`}>{name}</span>
        </div>
        <Timeline application={application} userId={userId} />
        <DocumentsCard application={application} userId={userId} />
        <AnalysesCard application={application} />
        <DeleteCard application={application} userId={userId} />
      </div>
    </>
  );
}
