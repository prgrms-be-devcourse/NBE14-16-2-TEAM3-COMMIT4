import { useCallback, useState } from "react";
import { flushSync } from "react-dom";

import { ConfirmDialog } from "@/components/confirm-dialog";

/**
 * 커리어 정보를 고치고 저장하지 않은 채 나가려 하면 한 번 묻는다. 양식을 담은 창에서 쓴다.
 *
 * 양식에 `onDirtyChange`를 넘기고, 나가는 동작을 `leave`로 감싸고, `leaveConfirm`을 창 뒤에 그린다.
 */
export function useLeaveConfirm() {
  const [dirty, setDirty] = useState(false);
  /** 묻는 동안 미뤄 둔 나가는 동작. `id`는 물을 때마다 바뀐다. */
  const [pending, setPending] = useState<{ id: number; go: () => void } | null>(null);

  const onDirtyChange = useCallback((next: boolean) => {
    setDirty(next);
    // 묻는 사이에 양식이 사라졌으면(뒤로 가기) 물을 것도 없다.
    if (!next) setPending(null);
  }, []);

  return {
    onDirtyChange,
    leave: (go: () => void) =>
      dirty ? setPending((last) => ({ id: (last?.id ?? 0) + 1, go })) : go(),
    leaveConfirm: pending && (
      <ConfirmDialog
        // Esc를 거듭 누르면 브라우저가 아래 창을 스스로 닫고, 다시 열린 창이 묻는 창을 덮는다. 그때 한 번 더
        // 물으므로 묻는 창을 새로 띄워 맨 위에 둔다.
        key={pending.id}
        open
        onClose={() => setPending(null)}
        title="저장하지 않은 내용이 있어요"
        description="나가면 고친 것이 사라져요. 계속 고치려면 취소를 눌러 주세요."
        confirmLabel="나가기"
        onConfirm={() => {
          // 묻는 창을 먼저 닫아야 그 아래 창이 닫힐 때 키보드 위치가 창을 연 버튼으로 돌아간다.
          flushSync(() => setPending(null));
          pending.go();
        }}
      />
    ),
  };
}
