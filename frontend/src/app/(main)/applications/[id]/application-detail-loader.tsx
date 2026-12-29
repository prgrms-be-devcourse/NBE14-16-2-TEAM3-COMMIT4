"use client";

import { useQuery } from "@tanstack/react-query";
import Link from "next/link";

import { PageHead } from "@/components/page-head";
import { ApiError } from "@/lib/api/client";
import { useSession } from "@/lib/auth/session";

import { LoadFailed, Loading } from "../../jobs/_components/load-state";
import { retryServerError } from "../../jobs/_lib/api";
import { isId } from "../../jobs/_lib/ids";
import { fetchApplication } from "../_lib/api";
import { ApplicationDetailView } from "./application-detail";

/** 지원 하나를 불러와 상세를 그린다. */
export function ApplicationDetailLoader({ id }: { id: string }) {
  const { user } = useSession();
  // 회원이 바뀌면 새로 그려 앞사람이 열어 둔 창을 남기지 않는다.
  return user && <Loaded key={user.id} id={id} userId={user.id} />;
}

function Loaded({ id, userId }: { id: string; userId: number }) {
  const valid = isId(id);
  const application = useQuery({
    queryKey: ["applications", "detail", id],
    queryFn: ({ signal }) => fetchApplication(id, signal),
    enabled: valid,
    retry: retryServerError,
    staleTime: 0,
  });

  // 보고 있는 사이에 다른 곳에서 지웠을 수 있어서, 받아 둔 내용보다 먼저 본다.
  const notFound =
    !valid || (application.error instanceof ApiError && application.error.status === 404);
  if (application.data && !notFound) {
    return <ApplicationDetailView application={application.data} userId={userId} />;
  }
  return (
    <>
      <PageHead title="지원 상세" />
      {notFound ? (
        <div className="empty">
          <b>찾는 지원이 없어요</b>
          <Link href="/applications" className="btn">
            지원 현황 보기
          </Link>
        </div>
      ) : application.error ? (
        <LoadFailed error={application.error} onRetry={application.refetch} />
      ) : (
        <Loading />
      )}
    </>
  );
}
