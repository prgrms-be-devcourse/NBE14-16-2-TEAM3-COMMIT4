import Link from "next/link";

import { AnalyzeButton } from "../../analyses/_components/analyze-button";
import { analyzedAt, VERDICT_NAMES } from "../../analyses/_lib/format";
import type { ApplicationDetail } from "../_lib/api";

/** 맞춤 서류 분석 버튼과 이 공고를 분석한 지난 결과 */
export function AnalysesCard({ application }: { application: ApplicationDetail }) {
  const { posting, analyses } = application;
  return (
    <section className="card col" aria-label="맞춤 서류 분석">
      <div className="row between wrap">
        <div>
          <h2>맞춤 서류 분석</h2>
          <p className="text-sub">붙인 문서를 이 공고의 요건과 비교해요.</p>
        </div>
        <AnalyzeButton postingId={posting.id} />
      </div>
      {analyses.length === 0 && <p className="text-sub">아직 분석한 결과가 없어요.</p>}
      {analyses.length > 0 && (
        <div>
          {analyses.map(({ id, verdict, requiredMatchRate, createdAt }) => (
            <Link key={id} href={`/analyses/${id}`} className="list-row">
              <div className="grow">
                <b>{verdict ? VERDICT_NAMES[verdict] : "분석하지 못했어요"}</b>
                <div className="text-sub">{analyzedAt(createdAt)}</div>
              </div>
              {requiredMatchRate === null ? (
                <span className="tag">분석 불가</span>
              ) : (
                <span className="tag is-match">일치율 {requiredMatchRate}%</span>
              )}
            </Link>
          ))}
        </div>
      )}
    </section>
  );
}
