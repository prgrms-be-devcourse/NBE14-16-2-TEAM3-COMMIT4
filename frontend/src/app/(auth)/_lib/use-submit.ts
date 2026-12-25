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
}: {
  send: (variables: Variables) => Promise<Data>;
  once?: boolean;
  onSuccess: (data: Data, variables: Variables) => void;
  onError: (error: Error, variables: Variables) => void;
}) {
  const locked = useRef(false);
  const { mutate, isPending, isSuccess, variables } = useMutation({
    mutationFn: send,
    onSuccess,
    onError,
    onSettled: (_data, error) => {
      locked.current = once && !error;
    },
  });

  function submit(next: Variables) {
    if (locked.current) return;
    locked.current = true;
    mutate(next);
  }

  return { submit, busy: isPending || (once && isSuccess), isSuccess, variables };
}
