"use client";

import { useInfiniteQuery } from "@tanstack/react-query";
import Link from "next/link";
import { useState } from "react";

import { MyPage } from "@/app/_mypage/my-page";
import { PaneState } from "@/app/_mypage/pane-state";
import { EmptyState } from "@/components/empty-state";
import { PageHead } from "@/components/page-head";
import { useToast } from "@/components/toast";
import { type SessionUser, useSession } from "@/lib/auth/session";
import { isSessionChanged } from "@/lib/auth/token";
import {
  type Notification,
  notificationListQuery,
  useReadAllNotifications,
  useReadNotification,
} from "@/lib/notifications";

import styles from "./notifications.module.css";

/** 알림 화면. 로그인한 뒤에만 그린다. */
export function Notifications() {
  const { user } = useSession();
  return user && <NotificationList key={user.id} user={user} />;
}

function NotificationList({ user }: { user: SessionUser }) {
  const toast = useToast();
  const [settingsOpen, setSettingsOpen] = useState(false);
  const list = useInfiniteQuery(notificationListQuery(user.id));
  const { mutate: read } = useReadNotification(user.id);
  const { readAll, busy: readingAll } = useReadAllNotifications(user.id, (error) => {
    if (!isSessionChanged(error)) toast(error.message);
  });
  const items = list.data?.pages.flatMap((page) => page.items);

  const settingsButton = (className: string) => (
    <button type="button" className={className} onClick={() => setSettingsOpen(true)}>
      알림 설정
    </button>
  );

  return (
    <>
      <PageHead title="알림" description="마감과 일정, 새 추천 공고를 알려 줘요.">
        <button
          type="button"
          className={`btn ${readingAll ? styles.waiting : ""}`}
          aria-disabled={readingAll}
          onClick={readAll}
        >
          모두 읽음
        </button>
        {settingsButton("btn")}
      </PageHead>

      <div className={`card ${styles.list}`}>
        {!items ? (
          <PaneState error={list.error} onRetry={() => void list.refetch()} />
        ) : items.length === 0 ? (
          <EmptyState
            title="새 알림이 없어요"
            description="일정과 담은 공고의 마감을 알림 설정에서 고른 날에 알려 줘요."
          >
            {settingsButton("btn sm")}
          </EmptyState>
        ) : (
          items.map((item) => (
            <NotificationRow
              key={item.id}
              notification={item}
              onRead={() => {
                if (!item.read) read(item.id);
              }}
            />
          ))
        )}
      </div>
      {list.hasNextPage && (
        <div className={`more ${styles.list}`}>
          {/* 실패하면 받은 목록은 두고 같은 자리에서 다시 부른다. */}
          <button
            type="button"
            className="btn"
            // 새로 받는 중에 이어 받으면 새로 받던 것이 버려진다.
            disabled={list.isFetching}
            onClick={() => void list.fetchNextPage()}
          >
            {list.isFetchNextPageError ? "다시 시도" : "더 보기"}
          </button>
        </div>
      )}

      {/* 닫으면 지운다. 다시 열 때 앞에서 보던 탭이 아니라 알림 설정부터 보여 준다. */}
      {settingsOpen && (
        <MyPage
          user={user}
          open
          initialTab="notifications"
          onClose={() => setSettingsOpen(false)}
        />
      )}
    </>
  );
}

function NotificationRow({
  notification,
  onRead,
}: {
  notification: Notification;
  onRead: () => void;
}) {
  const { title, body, read } = notification;
  return (
    <Link className="list-row" href={destination(notification)} onClick={onRead}>
      {read ? (
        <span className="unread-dot is-off" />
      ) : (
        <span className="unread-dot" role="img" aria-label="안 읽음" />
      )}
      <div className="grow">
        <b className={read ? "text-sub" : undefined}>{title}</b>
        {body && <div className="text-sub">{body}</div>}
      </div>
    </Link>
  );
}

/** 추천 알림은 추천 공고 목록으로, 나머지는 그 지원으로 간다. */
function destination({ type, applicationId }: Notification) {
  if (type === "RECOMMEND") return "/jobs?view=RECOMMENDED";
  return applicationId ? `/applications/${applicationId}` : "/applications";
}
