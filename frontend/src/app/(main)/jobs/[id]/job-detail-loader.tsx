"use client";

import { useQuery } from "@tanstack/react-query";
import Link from "next/link";

import { ApiError } from "@/lib/api/client";

import { LoadFailed, Loading } from "../_components/load-state";
import { fetchPosting, retryServerError } from "../_lib/api";
import { isId } from "../_lib/ids";
import { useListHref } from "../_lib/last-list";
import { JobDetail } from "./job-detail";

/** 공고 하나를 불러와 상세를 그린다. */
export function JobDetailLoader({ id }: { id: string }) {
  const valid = isId(id);
  const listHref = useListHref();
  const posting = useQuery({
    queryKey: ["posting", id],
    queryFn: ({ signal }) => fetchPosting(id, signal),
    enabled: valid,
    retry: retryServerError,
  });

  if (!valid || (posting.error instanceof ApiError && posting.error.status === 404)) {
    return (
      <div className="empty">
        <b>찾는 공고가 없어요</b>
        <Link href={listHref} className="btn">
          공고 보러 가기
        </Link>
      </div>
    );
  }
  if (posting.data) {
    return <JobDetail posting={posting.data} now={new Date()} />;
  }
  if (posting.error) {
    return <LoadFailed error={posting.error} onRetry={posting.refetch} />;
  }
  return <Loading />;
}
