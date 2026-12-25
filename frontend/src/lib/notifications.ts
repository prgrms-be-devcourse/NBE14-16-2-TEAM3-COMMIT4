import {
  infiniteQueryOptions,
  type QueryClient,
  queryOptions,
  useIsMutating,
  useMutation,
  useQueryClient,
} from "@tanstack/react-query";

import { apiFetch } from "@/lib/api/client";
import { QUICK_TIMEOUT_MS } from "@/lib/api/request";
import { retryUnlessTimeout } from "@/lib/auth/account";
import { requireSameUser } from "@/lib/auth/token";

/** 알림 하나(명세 7-1). 문구는 서버가 만든다. */
export type Notification = {
  id: number;
  type: "SCHEDULE" | "DEADLINE" | "RECOMMEND" | "POSTING_CHANGED";
  title: string;
  body: string | null;
  /** 추천 알림이면 null */
  applicationId: number | null;
  /** 추천 알림이 아니면 null */
  recommendCount: number | null;
  read: boolean;
  createdAt: string;
};

type NotificationPage = {
  items: Notification[];
  /** 이 쪽이 아니라 내 알림 전체에서 안 읽은 수 */
  unreadCount: number;
  nextCursor: string | null;
  hasNext: boolean;
};

const PATH = "/notifications";
const timeoutMs = QUICK_TIMEOUT_MS;

const notificationsKey = (userId: number) => ["notifications", userId];

/** 7-2. 위쪽 메뉴의 종에 쓴다. */
export const unreadCountQuery = (userId: number) =>
  queryOptions({
    queryKey: [...notificationsKey(userId), "unread-count"],
    queryFn: ({ signal }) =>
      apiFetch<{ count: number }>(`${PATH}/unread-count`, { signal, timeoutMs }),
    select: ({ count }) => count,
    retry: retryUnlessTimeout,
    staleTime: 0,
    refetchInterval: 60_000,
    refetchOnWindowFocus: true,
  });

/** 7-1. 최신 순으로 20개씩 */
export const notificationListQuery = (userId: number) =>
  infiniteQueryOptions({
    queryKey: [...notificationsKey(userId), "list"],
    queryFn: ({ pageParam, signal }) =>
      apiFetch<NotificationPage>(pageParam ? `${PATH}?cursor=${pageParam}` : PATH, {
        signal,
        timeoutMs,
      }),
    initialPageParam: "",
    getNextPageParam: (page) => page.nextCursor,
    retry: retryUnlessTimeout,
    // 들어올 때마다 새 알림이 있는지 본다.
    staleTime: 0,
  });

/**
 * 종의 숫자와 목록을 새로 받는다. 전에 보낸 요청의 늦은 답은 버려진다.
 *
 * 목록을 이어 받는 중이면 끝난 뒤에 새로 받는다. 바로 받으면 이어 받던 것이 버려진다.
 */
export async function refreshNotifications(queryClient: QueryClient, userId: number) {
  void refetch(queryClient, unreadCountQuery(userId).queryKey);
  await loadingMore(queryClient, userId);
  await refetch(queryClient, notificationListQuery(userId).queryKey);
}

async function refetch(queryClient: QueryClient, queryKey: readonly unknown[]) {
  // 처음 받는 중이면 `invalidateQueries`가 그 요청의 답을 그대로 쓰므로 먼저 취소한다.
  await queryClient.cancelQueries({ queryKey });
  await queryClient.invalidateQueries({ queryKey });
}

/** 목록을 이어 받는 중이면 끝날 때(실패해도) 풀린다. */
function loadingMore(queryClient: QueryClient, userId: number) {
  const { queryKey } = notificationListQuery(userId);
  const list = queryClient.getQueryCache().find({ queryKey });
  if (list?.state.fetchMeta?.fetchMore) return list.promise?.catch(() => {});
}

/** 7-3. 넘긴 번호의 알림을 읽음으로 바꾼다. */
export const useReadNotification = (userId: number) =>
  useRead(userId, (id: number) => ({
    send: () => apiFetch<void>(`${PATH}/${id}/read`, { method: "PATCH", timeoutMs }),
    reads: (notification) => notification.id === id,
  }));

/** 7-4. 모두 읽음으로 바꾼다. 바꾸는 동안 다시 부르면 무시한다. */
export function useReadAllNotifications(userId: number, onError: (error: Error) => void) {
  const queryClient = useQueryClient();
  const mutationKey = [...notificationsKey(userId), "read-all"];
  const { mutate } = useRead(
    userId,
    () => ({
      send: () => apiFetch<void>(`${PATH}/read-all`, { method: "POST", timeoutMs }),
      reads: () => true,
    }),
    { mutationKey, onError },
  );
  return {
    readAll: () => {
      // `busy`는 조금 늦게 바뀌어서, 그것만 보면 빠르게 두 번 누를 때 두 번 보낸다.
      if (!queryClient.isMutating({ mutationKey })) mutate(undefined);
    },
    busy: useIsMutating({ mutationKey }) > 0,
  };
}

function useRead<Target>(
  userId: number,
  plan: (target: Target) => {
    send: () => Promise<void>;
    /** 성공하면 읽은 것이 되는 알림 */
    reads: (notification: Notification) => boolean;
  },
  options: { mutationKey?: unknown[]; onError?: (error: Error) => void } = {},
) {
  const queryClient = useQueryClient();
  return useMutation({
    ...options,
    mutationFn: async (target: Target) => {
      requireSameUser(userId);
      await plan(target).send();
    },
    // 하나 읽음과 모두 읽음이 겹치면 서버에서 드물게 교착이 난다. 누른 순서대로 하나씩 보낸다.
    scope: { id: `notifications-${userId}` },
    networkMode: "always",
    onSuccess: (_data, target) => {
      const { reads } = plan(target);
      const markRead = () =>
        queryClient.setQueryData(
          notificationListQuery(userId).queryKey,
          (list) =>
            list && {
              ...list,
              pages: list.pages.map((page) => ({
                ...page,
                items: page.items.map((item) => (reads(item) ? { ...item, read: true } : item)),
              })),
            },
        );
      markRead();
      // 이어 받은 것은 받기 시작할 때의 목록에 붙어서, 그사이 바꾼 표시를 되돌린다.
      void loadingMore(queryClient, userId)?.then(markRead);
    },
    // 답만 늦고 처리는 끝났을 수 있어서 실패해도 새로 받는다.
    onSettled: () => {
      void refreshNotifications(queryClient, userId);
    },
  });
}
