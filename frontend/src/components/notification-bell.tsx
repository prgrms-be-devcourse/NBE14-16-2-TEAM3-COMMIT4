"use client";

import { useQuery, useQueryClient } from "@tanstack/react-query";
import Link from "next/link";
import { usePathname } from "next/navigation";
import { useEffect } from "react";

import { refreshNotifications, unreadCountQuery } from "@/lib/notifications";

import { BellIcon } from "./icons";

/** 위쪽 메뉴의 알림 종. 안 읽은 개수를 받지 못하면 알리지 않고 앞의 숫자를 둔다. */
export function NotificationBell({ userId }: { userId: number }) {
  const pathname = usePathname();
  const queryClient = useQueryClient();
  const { data: count = 0, refetch } = useQuery(unreadCountQuery(userId));

  // 화면을 옮길 때마다 새로 센다.
  useEffect(() => {
    void refetch({ cancelRefetch: false });
  }, [pathname, refetch]);

  const on = pathname === "/notifications";
  return (
    <Link
      href="/notifications"
      className={`icon-btn ${on ? "is-on" : ""}`}
      aria-label={count > 0 ? `알림 ${count}개 안 읽음` : "알림"}
      aria-current={on ? "page" : undefined}
      // 이미 알림 화면이면 주소가 그대로라 목록이 새로 오지 않는다.
      onClick={() => void refreshNotifications(queryClient, userId)}
    >
      <BellIcon />
      {count > 0 && <span className="count-badge">{count > 99 ? "99+" : count}</span>}
    </Link>
  );
}
