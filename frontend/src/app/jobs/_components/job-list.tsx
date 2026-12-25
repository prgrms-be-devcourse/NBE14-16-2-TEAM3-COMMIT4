"use client";

import {
  type InfiniteData,
  keepPreviousData,
  useInfiniteQuery,
  type UseInfiniteQueryResult,
} from "@tanstack/react-query";
import { useEffect } from "react";

import { fetchPostings, retryServerError } from "../_lib/api";
import { rememberList } from "../_lib/last-list";
import { toListQuery } from "../_lib/search-params";
import type { PostingList } from "../_lib/types";
import { useAddress } from "../_lib/use-address";
import { Lock } from "./icons";
import { JobFilters } from "./job-filters";
import { JobRow } from "./job-row";
import { LoadFailed, Loading } from "./load-state";
import { SearchBox } from "./search-box";

/** 공고 목록 화면. 조건은 주소에 둔다. */
export function JobList() {
  const [address, change] = useAddress();
  const query = toListQuery(new URLSearchParams(address));
  const keyword = query.get("query");

  useEffect(() => rememberList(address), [address]);

  function search(value: string) {
    change((params) => (value ? params.set("q", value) : params.delete("q")));
  }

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

      <SearchBox value={new URLSearchParams(address).get("q") ?? ""} onSearch={search} />

      <JobFilters query={query} change={change}>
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
      </JobFilters>

      <Results list={list} keyword={keyword} />
    </>
  );
}

function Results({
  list,
  keyword,
}: {
  list: UseInfiniteQueryResult<InfiniteData<PostingList>>;
  keyword: string | null;
}) {
  if (!list.data) {
    return list.error ? <LoadFailed error={list.error} onRetry={list.refetch} /> : <Loading />;
  }

  const items = list.data.pages.flatMap((page) => page.items);
  const { totalCount } = list.data.pages[list.data.pages.length - 1];
  const now = new Date();

  // 새 조건의 응답을 기다리는 동안 보이는 것은 이전 조건의 결과다.
  const waiting = list.isPlaceholderData;

  if (items.length === 0) {
    if (waiting) {
      return <Loading />;
    }
    return (
      <div className="empty">
        <b>{keyword ? `'${keyword}'가 들어간 공고가 없어요` : "조건에 맞는 공고가 없어요"}</b>
      </div>
    );
  }

  return (
    <>
      {waiting ? (
        <p className="count-line" role="status">
          찾는 중이에요
        </p>
      ) : (
        <p className="count-line">
          공고 <b>{totalCount}개</b>
        </p>
      )}
      <div className="job-list">
        {items.map((item) => (
          <JobRow key={item.id} posting={item} now={now} />
        ))}
      </div>
      {list.hasNextPage && !waiting && (
        <div className="more">
          {/* 실패하면 받은 목록은 두고 같은 자리에서 다시 부른다. */}
          <button
            type="button"
            className="btn"
            disabled={list.isFetchingNextPage}
            onClick={() => list.fetchNextPage()}
          >
            {list.isFetchNextPageError ? (
              "다시 시도"
            ) : (
              <>
                더 보기 <span className="text-sub">{totalCount - items.length}개 남음</span>
              </>
            )}
          </button>
        </div>
      )}
    </>
  );
}
