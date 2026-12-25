import Link from "next/link";

import { DdayBadge } from "../_components/dday-badge";
import { Lock } from "../_components/icons";
import { MyStatus } from "../_components/my-status";
import { deadlineDate, metaLine, SOURCE_NAMES } from "../_lib/format";
import { wasOpenedFromList } from "../_lib/from-list";
import type { PostingDetail } from "../_lib/types";
import styles from "./job-detail.module.css";
import { Requirements } from "./requirements";
import { sourceLink } from "./source-link";

/** 공고 상세의 보이는 부분. 불러오기는 page 에서 한다. */
export function JobDetail({ posting, now }: { posting: PostingDetail; now: Date }) {
  const { company, title, deadline, skills, myApplication, sourceRemoved } = posting;
  const link = sourceLink(posting);
  // 넣은 사람은 아래 꼬리표로 보여 주므로 설명줄에서 뺀다.
  const meta = metaLine({ ...posting, sourceType: null });
  const source = posting.sourceType && SOURCE_NAMES[posting.sourceType];

  return (
    <>
      <div className="page-head">
        <div>
          <h1>{company.name}</h1>
          <p className="text-sub">{[title, meta].filter(Boolean).join(" · ")}</p>
        </div>
        <div className="row wrap">
          {/* 목록에서 들어왔으면 뒤로 가서, 고른 조건과 보던 자리를 그대로 둔다. */}
          <Link
            href="/jobs"
            className="btn"
            onNavigate={(event) => {
              if (wasOpenedFromList(posting.id)) {
                event.preventDefault();
                window.history.back();
              }
            }}
          >
            목록
          </Link>
          {/* 담기는 로그인 연결(CM4-31) 뒤에 잇는다. */}
          {!myApplication && (
            <button type="button" className="btn" disabled>
              담기
              <Lock />
            </button>
          )}
          {/* 맞춤 요약 카드는 API 가 생긴 뒤, 분석 창은 CM4-81 에서 붙인다. */}
          <button type="button" className="btn primary" disabled>
            맞춤 서류 분석하기
            <Lock />
          </button>
        </div>
      </div>

      <div className={`card col ${styles.body}`}>
        <div className="row wrap">
          <DdayBadge posting={posting} now={now} />
          {deadline && <b>{deadlineDate(deadline)}</b>}
          {source && <span className="tag">{source}</span>}
          {myApplication && <MyStatus status={myApplication.status} />}
        </div>
        {sourceRemoved && (
          <p className="text-sub">원문이 내려간 공고예요{link && ". 링크가 안 열릴 수 있어요"}</p>
        )}
        {skills.length > 0 && (
          <section>
            <h3>요구 기술</h3>
            <div className="tags">
              {skills.map((skill) => (
                <span key={skill.id} className="tag">
                  {skill.name}
                </span>
              ))}
            </div>
          </section>
        )}
        <Requirements posting={posting} />
        <SourceSection link={link} hasDescription={Boolean(posting.description?.trim())} />
      </div>
    </>
  );
}

/** 원문 링크. 본문이 없는 공고는 원문에서 보라고 안내하고 버튼으로 보여 준다. */
function SourceSection({
  link,
  hasDescription,
}: {
  link: ReturnType<typeof sourceLink>;
  hasDescription: boolean;
}) {
  if (!link && hasDescription) {
    return null;
  }
  return (
    <section className="col">
      <h3>원문</h3>
      {!hasDescription && <p>자세한 내용은 회사 채용 페이지에서 볼 수 있어요</p>}
      {link && (
        <div className="row wrap">
          <a
            className={hasDescription ? "fg-accent" : "btn"}
            href={link.href}
            target="_blank"
            rel="noopener noreferrer"
          >
            {hasDescription ? link.href : "원문 보기"}
          </a>
          {link.attribution && <span className="hint">{link.attribution}</span>}
        </div>
      )}
    </section>
  );
}
