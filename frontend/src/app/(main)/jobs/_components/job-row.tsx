import Link from "next/link";

import { metaLine } from "../_lib/format";
import type { PostingSummary } from "../_lib/types";
import { DdayBadge } from "./dday-badge";
import { BookmarkIcon, Lock } from "./icons";
import styles from "./job-row.module.css";
import { MyStatus } from "./my-status";
import { recommendationLabel } from "./recommendation-mark";

// 로고 자리에 넣을 글자. "(주)", "[시험]" 같은 앞의 표시는 건너뛴다.
export const initial = (name: string) =>
  Array.from(name.replace(/^\s*(\([^)]*\)|\[[^\]]*\]|㈜)\s*/, "") || name)[0];

/** 공고 목록의 카드 한 줄 */
export function JobRow({ posting, now }: { posting: PostingSummary; now: Date }) {
  const { id, company, title, skills, isNew, myApplication } = posting;
  const applied = myApplication && myApplication.status !== "PREPARING";
  const recommended = recommendationLabel(posting.recommendation);

  return (
    <article className="job-row">
      <span className="logo-tile" style={{ width: 46, height: 46 }} aria-hidden="true">
        {initial(company.name)}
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
        {recommended && <div className="meta is-match">{recommended}</div>}
      </div>
      <div className={`tags ${styles.tags}`}>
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
