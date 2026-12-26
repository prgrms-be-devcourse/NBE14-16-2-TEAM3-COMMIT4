"use client";

import { useRouter } from "next/navigation";
import { useEffect } from "react";

import { currentNext, safeNext } from "@/lib/auth/next-path";
import { useSession } from "@/lib/auth/session";

/**
 * 로그인하면 원래 보려던 화면으로 보낸다. 이미 로그인한 사람이 들어와도 같다.
 *
 * `next`를 주지 않으면 주소의 `next`를 쓴다. 뒤로 가기로 로그인 화면에 돌아오지 않게 `replace`한다.
 */
export function LeaveWhenSignedIn({ next }: { next?: string | null }) {
  const { status } = useSession();
  const router = useRouter();

  useEffect(() => {
    if (status === "user") router.replace(safeNext(next === undefined ? currentNext() : next));
  }, [status, next, router]);

  return null;
}
