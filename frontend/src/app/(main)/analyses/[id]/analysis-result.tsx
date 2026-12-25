import { DOC_TYPE_NAMES, resultName, VERDICT_NAMES } from "../_lib/format";
import type { AnalysisItem, AnalysisResult, DocType, RequirementKind } from "../_lib/types";
import styles from "./analysis-result.module.css";

type DocName = (docType: DocType | null) => string | null;

/** 끝난 분석 하나: 일치율과 평가, 항목별 결과와 근거, 보완 제안, 읽은 문서. */
export function AnalysisResultView({ result }: { result: AnalysisResult }) {
  // 근거와 제안은 문서 종류만 알려 주므로, 읽은 문서에서 이름과 버전을 찾는다.
  const docName: DocName = (docType) =>
    docType &&
    (result.documents.find((document) => document.docType === docType)?.label ??
      DOC_TYPE_NAMES[docType]);
  const of = (kind: RequirementKind) => result.items.filter((item) => item.kind === kind);
  const required = of("REQUIRED");
  const preferred = of("PREFERRED");
  const talent = of("TALENT");
  const suggested = result.items.filter((item) => item.suggestion);

  if (result.status === "UNAVAILABLE") {
    return (
      <>
        <section className="card">
          <h2 className={styles.listTitle}>분석할 수 없었어요</h2>
          <p className={styles.text}>
            {result.unavailableReason ?? "공고나 문서에서 비교할 내용을 찾지 못했어요."}
          </p>
        </section>
        <ReadDocuments result={result} />
      </>
    );
  }

  return (
    <>
      <div className="grid grid-2-1">
        <section className="card col">
          <Summary result={result} required={required} />
          <div>
            <h3 className={styles.listTitle}>필수 요건별 결과</h3>
            <Items items={required} docName={docName} />
          </div>
        </section>
        <div className="col">
          {preferred.length > 0 && (
            <section className="card">
              <h2>우대사항</h2>
              <p className={`text-sub ${styles.listTitle}`}>일치율에는 넣지 않아요.</p>
              <Items items={preferred} docName={docName} />
            </section>
          )}
          {talent.length > 0 && (
            <section className="card">
              <h2 className={styles.listTitle}>인재상</h2>
              <Items items={talent} docName={docName} />
            </section>
          )}
          {suggested.length > 0 && (
            <section className="card">
              <h2 className={styles.listTitle}>보완 제안</h2>
              {suggested.map((item, index) => (
                <div key={index} className="list-row">
                  <div className={styles.text}>
                    <b>{item.postingQuote ?? "공고 요건"}</b>
                    <div className="text-sub">{item.suggestion?.text}</div>
                    {item.suggestion?.docType && (
                      <div className="text-sub">
                        고치면 좋은 문서: {docName(item.suggestion.docType)}
                      </div>
                    )}
                  </div>
                </div>
              ))}
            </section>
          )}
        </div>
      </div>
      <ReadDocuments result={result} />
    </>
  );
}

function Summary({ result, required }: { result: AnalysisResult; required: AnalysisItem[] }) {
  const rate = result.requiredMatchRate ?? 0;
  const confirmed = required.filter((item) => item.result === "CONFIRMED").length;
  const circumference = 2 * Math.PI * 48;

  return (
    <div className={`row wrap ${styles.summary}`}>
      <svg
        width="116"
        height="116"
        viewBox="0 0 116 116"
        role="img"
        aria-label={`필수 요건 ${required.length}개 중 ${confirmed}개 근거 확인`}
      >
        <circle className="ring-bg" cx="58" cy="58" r="48" fill="none" strokeWidth="10" />
        {/* 0% 에 둥근 끝을 두면 점이 찍힌다. */}
        {rate > 0 && (
          <circle
            className="ring-fg"
            cx="58"
            cy="58"
            r="48"
            fill="none"
            strokeWidth="10"
            strokeLinecap="round"
            strokeDasharray={`${(circumference * rate) / 100} ${circumference}`}
            transform="rotate(-90 58 58)"
          />
        )}
        {/* 받은 값을 그대로 적는다. 반올림하면 평가의 경계(75, 50)와 어긋날 수 있다. */}
        <text
          x="58"
          y="67"
          textAnchor="middle"
          fill="currentColor"
          className={String(rate).length > 2 ? styles.longRate : styles.rate}
        >
          {rate}%
        </text>
      </svg>
      <div>
        <p className="text-sub">필수 요건 일치율</p>
        {result.verdict && <h2>{VERDICT_NAMES[result.verdict]}</h2>}
        <p className="text-sub">
          필수 요건 {required.length}개 중 {confirmed}개에서 근거를 확인했어요.
        </p>
      </div>
    </div>
  );
}

function Items({ items, docName }: { items: AnalysisItem[]; docName: DocName }) {
  return items.map((item, index) => {
    const { name, tone } = resultName(item.result, item.kind);
    const { postingQuote, evidence } = item;
    const source = evidence?.quote ? docName(evidence.docType) : null;
    const missing = item.result === "NOT_FOUND" && !evidence?.quote;

    return (
      // 요건을 다시 정리하면 requirementId 가 null 이 되고, 목록은 순서가 바뀌지 않는다.
      <div key={index} className={`list-row wrap ${styles.item}`}>
        <span className={`status ${tone}`}>{name}</span>
        <div className={`grow ${styles.text}`}>
          <b>{postingQuote ?? "공고 요건"}</b>
          {item.kind === "REQUIRED" && ((source && item.result === "CONFIRMED") || missing) && (
            <div className="text-sub">
              {source ? `${source}에서 찾았어요.` : "고른 문서에서 찾지 못했어요."}
            </div>
          )}
          {(postingQuote || evidence?.quote || missing) && (
            <details className="evidence">
              <summary>근거 보기</summary>
              {postingQuote && (
                <p>
                  <small>공고 문장</small>
                  {postingQuote}
                </p>
              )}
              {evidence?.quote && (
                <p>
                  <small>{source ? `문서 문장 · ${source}` : "문서 문장"}</small>
                  {evidence.quote}
                </p>
              )}
              {missing && (
                <p>
                  <small>문서 문장</small>고른 문서에서 찾지 못했어요.
                </p>
              )}
            </details>
          )}
        </div>
      </div>
    );
  });
}

/** 파일이 지워져도 분석할 때 저장한 이름은 남는다. 파일을 여는 버튼은 두지 않는다. */
function ReadDocuments({ result }: { result: AnalysisResult }) {
  const labels = result.documents.map((document) => document.label).join(", ");
  return (
    <p className={`note ${styles.foot}`}>
      {labels && (
        <>
          읽은 문서: <b>{labels}</b> ·{" "}
        </>
      )}
      AI 분석은 참고용이에요.
    </p>
  );
}
