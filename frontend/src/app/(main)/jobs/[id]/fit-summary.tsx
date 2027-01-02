"use client";

import { useQuery } from "@tanstack/react-query";
import Link from "next/link";
import { type ReactNode, useEffect, useState } from "react";

import { EmptyState } from "@/components/empty-state";
import { ApiError } from "@/lib/api/client";
import { useSession } from "@/lib/auth/session";
import { useGoToLogin } from "@/lib/auth/use-go-to-login";

import { AnalyzeButton } from "../../analyses/_components/analyze-button";
import { DOC_TYPE_NAMES } from "../../analyses/_lib/format";
import type { DocType } from "../../analyses/_lib/types";
import { Loading } from "../_components/load-state";
import { FIT_NAMES } from "../_components/recommendation-mark";
import { CareerNeeded } from "../_components/recommended-notice";
import { fetchFitSummary, retryServerError } from "../_lib/api";
import type { FitSummary as Summary, PostingDetail } from "../_lib/types";
import styles from "./fit-summary.module.css";
import { NOT_WRITTEN } from "./requirements";

// 계산 중일 때 다시 부르는 간격과, 그만 부르는 시간
const POLL_MS = 2_000;
const POLL_LIMIT_MS = 30_000;

/** 공고 상세의 맞춤 요약 카드. 로그인한 회원만 서버를 부른다. */
export function FitSummary({ posting }: { posting: PostingDetail }) {
  const { status, user } = useSession();

  return (
    <section className={`card col ${styles.card}`} aria-labelledby="fit-summary">
      {user ? (
        <MemberSummary key={posting.id} posting={posting} userId={user.id} />
      ) : (
        <>
          <Head />
          {status === "guest" && <LoginNeeded />}
        </>
      )}
      <div>
        <AnalyzeButton postingId={posting.id} />
      </div>
    </section>
  );
}

function Head({ children }: { children?: ReactNode }) {
  return (
    <div className="row between wrap">
      <h2 id="fit-summary">맞춤 요약</h2>
      {children}
    </div>
  );
}

function MemberSummary({ posting, userId }: { posting: PostingDetail; userId: number }) {
  const [gaveUp, setGaveUp] = useState(false);
  // 커리어 정보나 베이스 문서를 저장하면 ["posting"] 을 다시 받게 하므로 그 아래에 둔다.
  const { data, error, refetch } = useQuery({
    queryKey: ["posting", String(posting.id), "fit-summary", userId],
    queryFn: ({ signal }) => fetchFitSummary(posting.id, signal),
    retry: retryServerError,
    refetchOnMount: "always",
    // 화면이 뒤에 있어도 30초는 흐르므로 그동안 부르지 않으면 결과를 놓친다.
    refetchIntervalInBackground: true,
    refetchInterval: ({ state }) =>
      !gaveUp && state.status !== "error" && state.data && "status" in state.data ? POLL_MS : false,
  });

  const calculating = !error && !!data && "status" in data;
  if (gaveUp && !calculating) setGaveUp(false);
  const [waited, setWaited] = useState(false);
  if (calculating && !waited) setWaited(true);
  useEffect(() => {
    if (!calculating) return;
    const timer = setTimeout(() => setGaveUp(true), POLL_LIMIT_MS);
    return () => clearTimeout(timer);
  }, [calculating]);

  let body = <Head />;
  // 받아 둔 요약이 있어도 지금은 볼 수 없다고 답하면 그 답을 보여 준다.
  if (error) {
    body = (
      <>
        <Head />
        <Unavailable error={error} onRetry={() => void refetch()} />
      </>
    );
  } else if (!data) {
    body = (
      <>
        <Head />
        <Loading />
      </>
    );
  } else if (!("status" in data)) {
    body = <Result posting={posting} summary={data} />;
  }

  let notice = "";
  if (calculating) {
    notice = gaveUp
      ? "계산이 오래 걸려요. 잠시 뒤에 이 화면을 다시 열어 주세요."
      : "맞춤 요약을 계산하고 있어요";
  } else if (waited) {
    notice = error ? "맞춤 요약 계산을 멈췄어요" : "맞춤 요약 계산이 끝났어요";
  }

  return (
    <>
      {body}
      {/* 화면 낭독기가 결과를 놓치지 않게 안내 영역은 그대로 두고 글만 바꾼다. 끝난 뒤의 글은 화면에 이미 보인다. */}
      <p className={calculating ? "text-sub" : styles.spoken} role="status">
        {notice}
      </p>
    </>
  );
}

/** 요약 대신 보여 주는 것. 무엇을 하면 볼 수 있는지 알 수 있는 답은 그 길을 보여 준다. */
function Unavailable({ error, onRetry }: { error: Error; onRetry: () => void }) {
  switch (error instanceof ApiError ? error.code : "") {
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
    // 다시 불러도 같으므로 다시 시도를 두지 않는다.
    case "REQUIREMENTS_NOT_READY":
    case "REQUIREMENTS_FAILED":
      return <p className="text-sub">{error.message}</p>;
    default:
      return (
        <EmptyState title="맞춤 요약을 불러오지 못했어요" description={error.message}>
          <button type="button" className="btn sm" onClick={onRetry}>
            다시 시도
          </button>
        </EmptyState>
      );
  }
}

function Result({ posting, summary }: { posting: PostingDetail; summary: Summary }) {
  const { fitLevel, isRecommended, reason, required } = summary;
  const items = [...required.items].sort((a, b) => Number(b.matched) - Number(a.matched));

  return (
    <>
      <Head>
        {fitLevel && (
          <span className={`row ${styles.row}`}>
            <span className="hint">맞는 정도 {FIT_NAMES[fitLevel]}</span>
            <span className={`tag ${isRecommended ? "is-match" : "is-missing"}`}>
              {isRecommended ? "추천해요" : "추천하지 않아요"}
            </span>
          </span>
        )}
      </Head>
      <p>{reason}</p>
      <p className="hint">베이스 문서와 커리어 프로필로 계산했어요. AI는 쓰지 않아요.</p>
      <div className="grid grid-2">
        <div>
          <h3>필수 요건</h3>
          {items.map((item) => (
            <Row
              key={item.requirementId}
              content={item.content}
              matched={item.matched}
              foundIn={item.foundIn}
            />
          ))}
          {required.uncountedItems.length > 0 && (
            <div className={styles.uncounted}>
              <p className="hint">비교하지 않은 요건</p>
              {required.uncountedItems.map((item) => (
                <div key={item.requirementId} className="list-row">
                  <span className="grow">{item.content}</span>
                </div>
              ))}
            </div>
          )}
          {items.length + required.uncountedItems.length === 0 && (
            <p className="text-sub">{NOT_WRITTEN}</p>
          )}
        </div>
        <div className="col">
          <Matched
            title="맞는 우대사항"
            items={summary.preferred.matchedItems.map((item) => ({
              id: item.requirementId,
              content: item.content,
              foundIn: item.foundIn,
            }))}
            empty={
              posting.requirements.preferred.length > 0 ? "맞는 우대사항이 없어요" : NOT_WRITTEN
            }
          />
          <Matched
            title="맞는 인재상"
            items={summary.talent.matchedTags.map((tag) => ({
              id: tag.id,
              content: tag.name,
              foundIn: tag.foundIn,
            }))}
            empty={posting.requirements.talent.length > 0 ? "맞는 인재상이 없어요" : NOT_WRITTEN}
          />
        </div>
      </div>
    </>
  );
}

function Matched({
  title,
  items,
  empty,
}: {
  title: string;
  items: { id: number; content: string; foundIn: DocType | null }[];
  empty: string;
}) {
  return (
    <div>
      <h3>{title}</h3>
      {items.length > 0 ? (
        items.map(({ id, content, foundIn }) => (
          <Row key={id} content={content} matched foundIn={foundIn} />
        ))
      ) : (
        <p className="text-sub">{empty}</p>
      )}
    </div>
  );
}

/** 맞은 것은 찾은 곳을 적는다. 찾은 문서가 없이 맞았으면 커리어 프로필에서 맞은 것이다. */
function Row({
  content,
  matched,
  foundIn,
}: {
  content: string;
  matched: boolean;
  foundIn: DocType | null;
}) {
  return (
    <div className={`list-row ${styles.row}`}>
      <span
        className={`step-dot ${matched ? "is-ok" : "is-bad"}`}
        role="img"
        aria-label={matched ? "맞음" : "부족"}
      >
        {matched ? "✓" : "✕"}
      </span>
      <span className="grow">{content}</span>
      {matched ? (
        <span className="tag">{foundIn ? DOC_TYPE_NAMES[foundIn] : "커리어 프로필"}</span>
      ) : (
        <span className="text-sub">없음</span>
      )}
    </div>
  );
}

function LoginNeeded() {
  const goToLogin = useGoToLogin();
  return (
    <EmptyState
      title="로그인이 필요한 기능이에요"
      description="이 공고가 내 서류와 얼마나 맞는지, 왜 그런지 보여 줘요."
    >
      <button type="button" className="btn sm primary" onClick={() => goToLogin("/login")}>
        로그인
      </button>
      <button type="button" className="btn sm" onClick={() => goToLogin("/signup")}>
        회원가입
      </button>
    </EmptyState>
  );
}
