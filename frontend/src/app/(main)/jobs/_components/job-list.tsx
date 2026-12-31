"use client";

import {
  type InfiniteData,
  useInfiniteQuery,
  type UseInfiniteQueryResult,
} from "@tanstack/react-query";

import { EmptyState } from "@/components/empty-state";
import { LoginLock, useRequireLogin } from "@/components/login-prompt";
import { ApiError } from "@/lib/api/client";
import { useSession } from "@/lib/auth/session";

import { fetchPostings, retryServerError } from "../_lib/api";
import { toListQuery } from "../_lib/search-params";
import type { PostingList } from "../_lib/types";
import { useAddress } from "../_lib/use-address";
import { ImportPosting } from "./import-posting";
import { JobFilters } from "./job-filters";
import { JobRow } from "./job-row";
import { LoadFailed, Loading } from "./load-state";
import { CareerNeeded, LoginNeeded } from "./recommended-notice";
import { SearchBox } from "./search-box";

const SAVED_LOGIN = "로그인하면 담은 공고를 볼 수 있어요.";

/** 공고 목록 화면. 조건은 주소에 둔다. */
export function JobList() {
  const [address, change] = useAddress();
  const query = toListQuery(new URLSearchParams(address));
  const recommended = query.get("view") === "RECOMMENDED";
  const saved = query.get("view") === "SAVED";
  // 추천 공고와 담은 공고는 내 것이라 로그인해야 본다.
  const personal = recommended || saved;
  const { status } = useSession();
  const requireLogin = useRequireLogin();

  function view(name: "recommended" | "saved" | null) {
    change((params) => (name ? params.set("view", name) : params.delete("view")));
  }

  function search(value: string) {
    change((params) => (value ? params.set("q", value) : params.delete("q")));
  }

  const list = useInfiniteQuery({
    queryKey: ["postings", query.toString()],
    queryFn: ({ pageParam, signal }) => fetchPostings(query, pageParam, signal),
    initialPageParam: "",
    getNextPageParam: (page) => page.nextCursor,
    // 검색과 조건만 바뀔 때는 이전 결과를 두고, 보기가 바뀌면 두지 않는다.
    placeholderData: (previous, previousQuery) =>
      new URLSearchParams(previousQuery?.queryKey[1]).get("view") === query.get("view")
        ? previous
        : undefined,
    retry: retryServerError,
    // 추천 공고와 담은 공고는 로그인한 것을 안 뒤에 부른다.
    enabled: !personal || status === "user",
  });

  return (
    <>
      <div className="page-head">
        <div>
          <h1>공고</h1>
          <p className="text-sub">
            {status === "guest"
              ? "로그인하지 않아도 공고를 찾아볼 수 있어요. 담기와 분석은 로그인한 뒤에 할 수 있어요."
              : "수집한 공고와 내가 가져온 공고를 함께 봐요."}
          </p>
        </div>
        <ImportPosting />
      </div>

      <SearchBox value={new URLSearchParams(address).get("q") ?? ""} onSearch={search} />

      <JobFilters query={query} change={change}>
        <div className="segmented">
          <button
            type="button"
            className={personal ? undefined : "is-on"}
            aria-pressed={!personal}
            onClick={() => view(null)}
          >
            전체
          </button>
          <button
            type="button"
            className={recommended ? "is-on" : undefined}
            aria-pressed={recommended}
            onClick={() => requireLogin(() => view("recommended"))}
          >
            추천 공고 <LoginLock />
          </button>
          <button
            type="button"
            className={saved ? "is-on" : undefined}
            aria-pressed={saved}
            onClick={() => requireLogin(() => view("saved"))}
          >
            담은 공고 <LoginLock />
          </button>
        </div>
      </JobFilters>

      {personal && status !== "user" ? (
        status === "guest" ? (
          <LoginNeeded description={saved ? SAVED_LOGIN : undefined} />
        ) : (
          <Loading />
        )
      ) : (
        <Results list={list} query={query} onShowAll={() => view(null)} />
      )}
    </>
  );
}

function Results({
  list,
  query,
  onShowAll,
}: {
  list: UseInfiniteQueryResult<InfiniteData<PostingList>>;
  query: URLSearchParams;
  onShowAll: () => void;
}) {
  const keyword = query.get("query");
  const recommended = query.get("view") === "RECOMMENDED";
  const saved = query.get("view") === "SAVED";

  // 받아 둔 목록이 있어도 로그인이 끝났거나 커리어 정보를 비웠으면 보여 주지 않는다.
  if ((recommended || saved) && list.error instanceof ApiError) {
    if (list.error.status === 401) {
      return <LoginNeeded description={saved ? SAVED_LOGIN : undefined} />;
    }
    if (list.error.code === "CAREER_PROFILE_REQUIRED") {
      return <CareerNeeded />;
    }
  }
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
    // 검색이나 조건 없이 비었으면 추천이나 담은 것 자체가 없는 것이다.
    const unfiltered = [...query.keys()].every((key) => key === "view" || key === "hideClosed");
    if (saved && unfiltered) {
      return (
        <EmptyState
          title="아직 담은 공고가 없어요"
          description="공고를 담으면 지원 현황의 준비 중에 들어가요."
        >
          <button type="button" className="btn sm" onClick={onShowAll}>
            전체 공고 보기
          </button>
        </EmptyState>
      );
    }
    if (recommended && unfiltered) {
      return (
        <EmptyState
          title="추천할 공고가 없어요"
          description="커리어 프로필에서 스킬을 추가하거나 이력서를 올려 보세요."
        />
      );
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
