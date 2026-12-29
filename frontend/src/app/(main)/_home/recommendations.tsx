import Link from "next/link";

import { EmptyState } from "@/components/empty-state";

import { DdayBadge } from "../jobs/_components/dday-badge";
import { initial } from "../jobs/_components/job-row";
import { recommendationLabel } from "../jobs/_components/recommendation-mark";
import { CareerNeeded } from "../jobs/_components/recommended-notice";
import type { Home } from "./api";
import styles from "./home.module.css";

export function Recommendations({
  recommendations: { conditionText, items, unavailableReason },
}: {
  recommendations: Home["recommendations"];
}) {
  return (
    <section className="card" aria-labelledby="home-recommendations">
      <div className={`row between ${styles.head}`}>
        <div>
          <h2 id="home-recommendations">내 서류와 맞는 공고</h2>
          {conditionText !== null && <p className="text-sub">조건: {conditionText}</p>}
        </div>
        <Link href="/jobs?view=recommended" className="btn sm">
          전체 보기
        </Link>
      </div>
      {body()}
    </section>
  );

  function body() {
    switch (unavailableReason) {
      case "CAREER_PROFILE_REQUIRED":
        return <CareerNeeded />;
      case "BASE_RESUME_REQUIRED":
        return (
          <EmptyState
            title="베이스 이력서를 정하면 볼 수 있어요"
            description="내 문서에서 이력서를 올리고 베이스로 정해 주세요."
          >
            <Link href="/documents" className="btn sm">
              내 문서로 가기
            </Link>
          </EmptyState>
        );
      case "NO_RECOMMENDATIONS":
        return (
          <EmptyState
            title="추천할 공고가 없어요"
            description="커리어 프로필에서 스킬을 추가하거나 이력서를 올려 보세요."
          />
        );
      case null:
        return <Cards items={items} />;
    }
  }
}

function Cards({ items }: { items: Home["recommendations"]["items"] }) {
  const now = new Date();

  return (
    <div className="rec-grid">
      {items.map((posting) => {
        const { id, company, title, region, isNew } = posting;
        const recommended = recommendationLabel(posting.recommendation);
        return (
          <Link key={id} href={`/jobs/${id}`} className="rec-card">
            <span className="row between">
              <span className="logo-tile" style={{ width: 38, height: 38 }} aria-hidden="true">
                {initial(company.name)}
              </span>
              <DdayBadge posting={posting} now={now} />
            </span>
            <span>
              <b>{title}</b>
              <span className="text-sub">
                {[company.name, region?.name].filter(Boolean).join(" · ")}
              </span>
            </span>
            {recommended && <span className="meta is-match">{recommended}</span>}
            {isNew && (
              <span>
                <span className="tag is-outline">새 공고</span>
              </span>
            )}
          </Link>
        );
      })}
    </div>
  );
}
