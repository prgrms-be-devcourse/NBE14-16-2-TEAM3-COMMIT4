"use client";

import {
  type InfiniteData,
  keepPreviousData,
  useInfiniteQuery,
  type UseInfiniteQueryResult,
} from "@tanstack/react-query";
import { useSearchParams } from "next/navigation";

import { fetchPostings, retryServerError } from "../_lib/api";
import { toListQuery } from "../_lib/search-params";
import type { PostingList } from "../_lib/types";
import { Lock } from "./icons";
import { JobRow } from "./job-row";
import { LoadFailed, Loading } from "./load-state";

/** 공고 목록 화면. 조건은 주소에 둔다. */
export function JobList() {
  const address = useSearchParams();
  const query = toListQuery(new URLSearchParams(address.toString()));

  const list = useInfiniteQuery({
    queryKey: ["postings", query.toString()],
    queryFn: ({ pageParam, signal }) => fetchPostings(query, pageParam, signal),
    initialPageParam: "",
    getNextPageParam: (page) => page.nextCursor,
    placeholderData: keepPreviousData,
    retry: retryServerError,
  });

  return (
    <>
      <div className="page-head">
        <div>
          <h1>공고</h1>
          <p className="text-sub">
            로그인하지 않아도 공고를 찾아볼 수 있어요. 담기와 분석은 로그인한 뒤에 할 수 있어요.
          </p>
        </div>
      </div>

      <div className="row wrap filter-bar">
        <div className="segmented">
          <button type="button" className="is-on" aria-pressed="true">
            전체
          </button>
          {/* 로그인 연결(CM4-31) 뒤에 연다. */}
          <button type="button" aria-pressed="false" disabled>
            추천 공고 <Lock />
          </button>
          <button type="button" aria-pressed="false" disabled>
            담은 공고 <Lock />
          </button>
        </div>
      </div>

      <Results list={list} />
    </>
  );
}

function Results({ list }: { list: UseInfiniteQueryResult<InfiniteData<PostingList>> }) {
  if (!list.data) {
    return list.error ? <LoadFailed error={list.error} onRetry={list.refetch} /> : <Loading />;
  }

  const items = list.data.pages.flatMap((page) => page.items);
  const { totalCount } = list.data.pages[list.data.pages.length - 1];
  const now = new Date();

  return (
    <>
      <p className="count-line">
        공고 <b>{totalCount}개</b>
      </p>
      <div className="job-list">
        {items.map((item) => (
          <JobRow key={item.id} posting={item} now={now} />
        ))}
      </div>
    </>
  );
}
