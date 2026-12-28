"use client";

import { useQuery } from "@tanstack/react-query";
import Link from "next/link";

import { PageHead } from "@/components/page-head";
import { ApiError } from "@/lib/api/client";
import { useSession } from "@/lib/auth/session";

import { LoadFailed, Loading } from "../../jobs/_components/load-state";
import { retryServerError } from "../../jobs/_lib/api";
import { isId } from "../../jobs/_lib/ids";
import { fetchDocument } from "../_lib/api";
import { DocumentDetailView } from "./document-detail";

const READING_POLL_MS = 2000;

/** 문서 하나를 불러와 상세를 그린다. */
export function DocumentLoader({ id }: { id: string }) {
  const { user } = useSession();
  const valid = isId(id);
  const document = useQuery({
    queryKey: ["document", id],
    queryFn: ({ signal }) => fetchDocument(id, signal),
    enabled: valid,
    retry: retryServerError,
    staleTime: 0,
    // '읽는 중' 표시가 끝난 뒤에도 남지 않게 한다.
    refetchInterval: ({ state }) =>
      state.data?.versions.some(({ review }) => review?.status === "PROCESSING")
        ? READING_POLL_MS
        : false,
  });

  // 다른 곳에서 지운 문서는 앞서 받은 것이 남아 있어도 보여 주지 않는다.
  if (!valid || (document.error instanceof ApiError && document.error.status === 404)) {
    return (
      <>
        <PageHead title="문서 상세" />
        <div className="empty">
          <b>찾는 문서가 없어요</b>
          <Link href="/documents" className="btn">
            내 문서 보기
          </Link>
        </div>
      </>
    );
  }
  if (document.data && user) {
    // 회원이나 문서가 바뀌면 새로 그려 앞의 창과 고른 버전을 남기지 않는다.
    return (
      <DocumentDetailView key={`${user.id}:${id}`} userId={user.id} document={document.data} />
    );
  }
  return (
    <>
      <PageHead title="문서 상세" />
      {document.error ? (
        <LoadFailed error={document.error} onRetry={document.refetch} />
      ) : (
        <Loading />
      )}
    </>
  );
}
