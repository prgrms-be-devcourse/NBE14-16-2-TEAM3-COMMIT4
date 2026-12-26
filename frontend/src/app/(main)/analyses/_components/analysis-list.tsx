"use client";

import { useInfiniteQuery, useQuery } from "@tanstack/react-query";
import Link from "next/link";

import { EmptyState } from "@/components/empty-state";

import { LoadFailed, Loading } from "../../jobs/_components/load-state";
import { retryServerError } from "../../jobs/_lib/api";
import { fetchAiUsage, fetchAnalyses } from "../_lib/api";
import { analyzedAt } from "../_lib/format";
import type { AnalysisSummary } from "../_lib/types";
import { useCurrentAnalysis } from "../_lib/use-current-analysis";
import styles from "./analysis-list.module.css";

/** 'AI 분석' 메뉴: 오늘 남은 횟수, 마지막 시도 실패 안내, 내 지난 분석(최신 순). */
export function AnalysisList() {
  // 방금 끝난 분석과 방금 쓴 횟수가 보이도록 화면을 열 때마다 다시 읽는다.
  const usage = useQuery({
    queryKey: ["ai-usage"],
    queryFn: ({ signal }) => fetchAiUsage(signal),
    retry: retryServerError,
    staleTime: 0,
  }).data?.ANALYSIS;
  const current = useCurrentAnalysis();

  return (
    <div className="col">
      <p className="note">
        분석은 공고 상세나 지원 상세의 &apos;맞춤 서류 분석하기&apos;에서 시작해요.
        {usage && (
          <>
            {" "}
            오늘 남은 횟수는{" "}
            <b>
              {usage.remaining} / {usage.limit}
            </b>
            이에요.
          </>
        )}
      </p>
      {current?.status === "FAILED" && (
        <p className="note" role="status">
          마지막 분석을 마치지 못했어요.
          {current.postingId !== null && (
            <>
              {" "}
              <Link href={`/jobs/${current.postingId}`} className={styles.link}>
                공고 보기
              </Link>
            </>
          )}
        </p>
      )}
      <section className={`card ${styles.card}`}>
        <h2 className={styles.title}>지난 분석</h2>
        <PastAnalyses />
      </section>
    </div>
  );
}

function PastAnalyses() {
  const list = useInfiniteQuery({
    queryKey: ["analyses"],
    queryFn: ({ pageParam, signal }) => fetchAnalyses(pageParam, signal),
    initialPageParam: "",
    getNextPageParam: (page) => page.nextCursor,
    retry: retryServerError,
    staleTime: 0,
  });

  if (!list.data) {
    return list.error ? <LoadFailed error={list.error} onRetry={list.refetch} /> : <Loading />;
  }

  const items = list.data.pages.flatMap((page) => page.items);
  if (items.length === 0) {
    return (
      <EmptyState title="아직 분석한 공고가 없어요">
        <Link href="/jobs" className="btn">
          공고 보러 가기
        </Link>
      </EmptyState>
    );
  }

  return (
    <>
      <div>
        {items.map((item) => (
          <Row key={item.id} item={item} />
        ))}
      </div>
      {list.hasNextPage && (
        <div className="more">
          {/* 실패하면 받은 목록은 두고 같은 자리에서 다시 부른다. 목록을 다시 읽는 중에 누르면
              그 읽기가 취소돼 새 분석이 빠지므로 막는다. */}
          <button
            type="button"
            className="btn"
            disabled={list.isFetching}
            onClick={() => list.fetchNextPage()}
          >
            {list.isFetchNextPageError ? "다시 시도" : "더 보기"}
          </button>
        </div>
      )}
    </>
  );
}

function Row({ item }: { item: AnalysisSummary }) {
  return (
    <Link href={`/analyses/${item.id}`} className="list-row">
      <div className={`grow ${styles.text}`}>
        <b>
          {item.companyName} · {item.postingTitle}
        </b>
        <div className="text-sub">
          {[item.documentLabels.join(", "), analyzedAt(item.createdAt)].filter(Boolean).join(" · ")}
        </div>
      </div>
      {item.status === "UNAVAILABLE" ? (
        <span className="tag">분석 불가</span>
      ) : (
        <span className="tag is-match">일치율 {item.requiredMatchRate}%</span>
      )}
    </Link>
  );
}
