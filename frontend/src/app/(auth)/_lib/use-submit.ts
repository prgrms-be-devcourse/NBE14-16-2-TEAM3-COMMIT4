import { useMutation } from "@tanstack/react-query";
import { useRef } from "react";

/**
 * 양식을 보낸다. 보내는 동안 다시 부르면 무시한다.
 *
 * `isPending`은 조금 늦게 바뀌어서, 그것만 보면 빠르게 두 번 누를 때 두 번 보낸다.
 * `once`면 성공한 뒤에도 막는다. 로그인처럼 성공하면 화면을 떠나는 일에 쓴다.
 */
export function useSubmit<Data, Variables>({
  send,
  once = false,
  onSuccess,
  onError,
  move,
}: {
  send: (variables: Variables) => Promise<Data>;
  once?: boolean;
  onSuccess: (data: Data, variables: Variables) => void;
  onError: (error: Error, variables: Variables) => void;
  /** 응답을 받은 뒤의 화면 이동. 기다리는 사이에 이 화면을 떠났으면 부르지 않는다. */
  move?: { onSuccess?: () => void; onError?: (error: Error) => void };
}) {
  const locked = useRef(false);
  const { mutate, isPending, isSuccess, variables } = useMutation({
    mutationFn: send,
    // 기본값은 인터넷이 끊기면 멈췄다가 연결될 때 저절로 보낸다. 바로 실패를 알린다.
    networkMode: "always",
    onSuccess,
    onError,
    onSettled: (_data, error) => {
      locked.current = once && !error;
    },
  });

  function submit(next: Variables) {
    if (locked.current) return;
    locked.current = true;
    mutate(next, move);
  }

  return { submit, busy: isPending || (once && isSuccess), isSuccess, variables };
}
