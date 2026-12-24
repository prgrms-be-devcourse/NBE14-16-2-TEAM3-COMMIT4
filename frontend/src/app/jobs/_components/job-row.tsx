import Link from "next/link";

import { metaLine } from "../_lib/format";
import type { PostingSummary } from "../_lib/types";
import { DdayBadge } from "./dday-badge";
import { BookmarkIcon, Lock } from "./icons";
import styles from "./job-row.module.css";
import { MyStatus } from "./my-status";

/** 공고 목록의 카드 한 줄 */
export function JobRow({ posting, now }: { posting: PostingSummary; now: Date }) {
  const { id, company, title, skills, isNew, myApplication } = posting;
  const applied = myApplication && myApplication.status !== "PREPARING";

  return (
    <article className="job-row">
      <span className="logo-tile" style={{ width: 46, height: 46 }} aria-hidden="true">
        {Array.from(company.name)[0]}
      </span>
      <div className={styles.info}>
        <div className="company">
          {company.name} {isNew && <span className="tag is-outline">새 공고</span>}{" "}
          {myApplication?.status === "PREPARING" && <MyStatus status="PREPARING" />}
        </div>
        <Link href={`/jobs/${id}`} className="job-link">
          <h3>{title}</h3>
        </Link>
        <div className="meta">{metaLine(posting)}</div>
      </div>
      <div className="tags">
        {skills.map((skill) => (
          <span key={skill.id} className="tag">
            {skill.name}
          </span>
        ))}
      </div>
      <div className={`row ${styles.side}`}>
        <DdayBadge posting={posting} now={now} />
        {applied ? (
          <MyStatus status={myApplication.status} />
        ) : (
          // 담기는 로그인 연결(CM4-31) 뒤에 잇는다. 그때까지는 잠긴 자리만 둔다.
          <button
            type="button"
            className="icon-btn sm"
            disabled
            aria-label={`${company.name} 공고 담기`}
          >
            <BookmarkIcon />
            <Lock />
          </button>
        )}
      </div>
    </article>
  );
}
