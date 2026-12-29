import { useQueryClient } from "@tanstack/react-query";

import { errorMessage } from "@/app/(auth)/_lib/error-message";
import { useSubmit } from "@/app/(auth)/_lib/use-submit";
import { useToast } from "@/components/toast";
import { ApiError } from "@/lib/api/client";
import { getAccessToken, isSessionChanged, requireSameUser } from "@/lib/auth/token";

import { STORAGE_FULL } from "../../documents/_lib/format";

/** 파일을 보낸 뒤 답을 못 받았을 때. 다시 올리면 하나 더 생길 수 있어서 먼저 확인하게 한다. */
export const MAY_BE_UPLOADED =
  "서버의 답을 받지 못했어요. 이미 올라갔을 수 있으니 문서 칸을 확인해 주세요";

/**
 * 붙인 문서를 바꾸는 요청. 보내는 동안 다시 부르면 무시한다.
 *
 * 답만 못 받고 처리됐거나 그새 다른 곳에서 바뀌었을 수 있어서, 실패해도 지원과 문서를 새로 받는다.
 */
export function useDocumentChange<Data, Variables>({
  userId,
  send,
  onSuccess,
  onError,
  move,
}: {
  userId: number;
  send: (variables: Variables) => Promise<Data>;
  onSuccess: (data: Data) => void;
  /** 알림 글 말고 따로 할 일이 있는 실패면 처리하고 true 를 돌려준다. */
  onError?: (error: Error) => boolean;
  move?: { onSuccess?: () => void };
}) {
  const client = useQueryClient();
  const toast = useToast();

  async function refresh() {
    const keys = [["applications"], ["documents"], ["document"]];
    // 처음 받는 중이면 `invalidateQueries`가 그 요청의 답을 그대로 쓰므로 먼저 취소한다.
    await Promise.all(keys.map((queryKey) => client.cancelQueries({ queryKey })));
    await Promise.all(keys.map((queryKey) => client.invalidateQueries({ queryKey })));
  }

  return useSubmit({
    send: async (variables: Variables) => {
      try {
        // 토큰부터 준비한다. 여기서 실패하면 요청은 보내지도 않은 것이다.
        await getAccessToken();
        requireSameUser(userId);
        return await send(variables);
      } finally {
        // 기다리는 사이에 회원이 바뀌었으면 결과를 새 회원에게 알리지 않는다.
        requireSameUser(userId);
      }
    },
    onSuccess: (data) => {
      void refresh();
      onSuccess(data);
    },
    onError: (error) => {
      if (isSessionChanged(error)) return;
      void refresh();
      if (onError?.(error)) return;
      const full = error instanceof ApiError && error.code === "STORAGE_LIMIT_EXCEEDED";
      toast(full ? STORAGE_FULL : errorMessage(error));
    },
    move,
  });
}
