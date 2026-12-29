import { useMutation, useMutationState, useQueryClient } from "@tanstack/react-query";
import { useState } from "react";

import { useToast } from "@/components/toast";
import { ApiError } from "@/lib/api/client";

import { APPLICATION_STATUSES } from "../../jobs/_lib/format";
import type { ApplicationStatus } from "../../jobs/_lib/types";
import { type ApplicationSummary, changeStatus, DOC_TYPES } from "../_lib/api";

type Move = { application: ApplicationSummary; to: ApplicationStatus };
/** `confirmNoDocuments` 는 확인 창에서 붙인 문서가 없다고 알렸을 때만 true */
type Change = Move & { confirmNoDocuments: boolean };
type Question = Move & { noDocuments: boolean };

const MUTATION_KEY = ["applications", "status"];

/** 보드와 목록이 함께 쓰는 상태 바꾸기 */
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
    onSuccess: (_, { application, to }) => {
      toast(`'${APPLICATION_STATUSES[to].name}'(으)로 바꿨어요`);
      // 새로 받을 때까지 끝내지 않아, 카드가 잠깐 원래 자리로 돌아가지 않는다.
      return refresh(application);
    },
    onError: (error, { application, to }) => {
      // 그새 다른 곳에서 문서를 뗐다. 문서가 없다고 알리고 다시 묻는다.
      if (error instanceof ApiError && error.code === "NO_DOCUMENTS_ATTACHED") {
        setAsking({ application, to, noDocuments: true });
      } else {
        toast(error.message);
      }
      // 기다리지 않아야 카드가 바로 원래 자리로 돌아간다.
      void refresh(application);
    },
  });

  /** 지원과, 내 지원 상태를 보여 주는 공고 화면을 새로 받는다. */
  function refresh({ posting }: ApplicationSummary) {
    client.invalidateQueries({ queryKey: ["postings"] });
    client.invalidateQueries({ queryKey: ["posting", String(posting.id)] });
    return client.invalidateQueries({ queryKey: ["applications"] });
  }

  return {
    /** 지금 화면에 보일 상태 */
    statusOf: (application: ApplicationSummary) =>
      pending.get(application.id) ?? application.status,
    isPending: (application: ApplicationSummary) => pending.has(application.id),
    change(application: ApplicationSummary, to: ApplicationStatus) {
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
