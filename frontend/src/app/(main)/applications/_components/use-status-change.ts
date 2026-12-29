import {
  CancelledError,
  type InfiniteData,
  type QueryClient,
  useMutation,
  useMutationState,
  useQueryClient,
} from "@tanstack/react-query";
import { useState } from "react";

import { useToast } from "@/components/toast";
import { ApiError } from "@/lib/api/client";

import type { DocType } from "../../analyses/_lib/types";
import { APPLICATION_STATUSES } from "../../jobs/_lib/format";
import type { ApplicationStatus } from "../../jobs/_lib/types";
import {
  type ApplicationBoard,
  type ApplicationDetail,
  type ApplicationList,
  type ApplicationSummary,
  changeStatus,
  DOC_TYPES,
  STATUS_ORDER,
} from "../_lib/api";

/** 상태를 바꿀 지원. 보드, 목록, 상세가 저마다 가진 모양에서 필요한 칸만 받는다. */
export type StatusTarget = {
  id: number;
  status: ApplicationStatus;
  posting: { id: number; companyName: string };
  /** 붙인 문서가 없는 칸은 null */
  documents: Record<DocType, object | null>;
};

type Move = { application: StatusTarget; to: ApplicationStatus };
/** `confirmNoDocuments` 는 확인 창에서 붙인 문서가 없다고 알렸을 때만 true */
type Change = Move & { confirmNoDocuments: boolean };
type Question = Move & { noDocuments: boolean };

const MUTATION_KEY = ["applications", "status"];

/**
 * 받아 둔 보드와 목록에 새 상태를 써서, 새로 받지 못해도 옛 상태로 돌아가지 않게 한다.
 *
 * 상태로 거른 목록에서 빼거나 상태별 개수를 고치지는 않는다. 새로 받을 때 서버의 답으로 맞춘다.
 */
function writeStatus(client: QueryClient, id: number, status: ApplicationStatus) {
  const write = (items: ApplicationSummary[]) =>
    items.map((item) => (item.id === id ? { ...item, status } : item));

  client.setQueryData<ApplicationBoard>(["applications", "board"], (board) => {
    if (!board) return board;
    const items = write(STATUS_ORDER.flatMap((each) => board[each]));
    return Object.fromEntries(
      STATUS_ORDER.map((each) => [each, items.filter((item) => item.status === each)]),
    ) as ApplicationBoard;
  });
  client.setQueriesData<InfiniteData<ApplicationList>>(
    { queryKey: ["applications", "list"] },
    (list) =>
      list && {
        ...list,
        pages: list.pages.map((page) => ({ ...page, items: write(page.items) })),
      },
  );
}

/** 보드, 목록, 상세가 함께 쓰는 상태 바꾸기 */
export function useStatusChange() {
  const toast = useToast();
  const client = useQueryClient();
  /** 확인 창에서 묻는 중인 변경 */
  const [asking, setAsking] = useState<Question | null>(null);

  // 보낸 요청에서 바로 읽으므로, 실패하면 저절로 원래 상태로 보이고 여러 건을 함께 보낼 수 있다.
  const pending = new Map(
    useMutationState({
      filters: { mutationKey: MUTATION_KEY, status: "pending" },
      select: (mutation) => mutation.state.variables as Change,
    }).map(({ application, to }) => [application.id, to]),
  );

  const { mutate } = useMutation({
    mutationKey: MUTATION_KEY,
    mutationFn: ({ application, to, confirmNoDocuments }: Change) =>
      changeStatus(application.id, to, confirmNoDocuments),
    onSuccess: async (detail, { application, to }) => {
      const changed = `'${APPLICATION_STATUSES[to].name}'(으)로 바꿨어요`;
      toast(changed);
      // 먼저 떠난 조회가 늦게 와서 옛 상태로 덮지 않게 한다.
      await client.cancelQueries({ queryKey: ["applications"] });
      writeStatus(client, application.id, to);
      client.setQueryData<ApplicationDetail>(
        ["applications", "detail", String(application.id)],
        (old) => old && detail,
      );
      try {
        await refresh(application);
      } catch (error) {
        // 함께 바꾼 다른 지원이 이 조회를 취소했으면 그쪽에서 새로 받는다.
        if (error instanceof CancelledError) return;
        toast(`${changed}. 지원 현황은 새로 불러오지 못했어요`);
      }
    },
    onError: (error, { application, to }) => {
      // 그새 다른 곳에서 문서를 뗐다. 문서가 없다고 알리고 다시 묻는다.
      if (error instanceof ApiError && error.code === "NO_DOCUMENTS_ATTACHED") {
        setAsking({ application, to, noDocuments: true });
      } else {
        toast(error.message);
      }
      // 기다리지 않아야 카드가 바로 원래 자리로 돌아간다.
      refresh(application).catch(() => {});
    },
  });

  /** 지원과, 내 지원 상태를 보여 주는 공고 화면을 새로 받는다. 지원을 못 받으면 reject 한다. */
  function refresh({ posting }: StatusTarget) {
    client.invalidateQueries({ queryKey: ["postings"] });
    client.invalidateQueries({ queryKey: ["posting", String(posting.id)] });
    return client.invalidateQueries({ queryKey: ["applications"] }, { throwOnError: true });
  }

  return {
    /** 지금 화면에 보일 상태 */
    statusOf: (application: StatusTarget) => pending.get(application.id) ?? application.status,
    isPending: (application: StatusTarget) => pending.has(application.id),
    change(application: StatusTarget, to: ApplicationStatus) {
      if (to === application.status || pending.has(application.id)) return;
      // 처음 지원할 때는 문서가 잠기므로 먼저 묻는다.
      if (application.status === "PREPARING") {
        const noDocuments = DOC_TYPES.every((type) => !application.documents[type]);
        setAsking({ application, to, noDocuments });
      } else {
        mutate({ application, to, confirmNoDocuments: false });
      }
    },
    asking,
    cancel: () => setAsking(null),
    confirm() {
      if (!asking) return;
      setAsking(null);
      const { application, to, noDocuments } = asking;
      mutate({ application, to, confirmNoDocuments: noDocuments });
    },
  };
}

export type StatusChange = ReturnType<typeof useStatusChange>;
