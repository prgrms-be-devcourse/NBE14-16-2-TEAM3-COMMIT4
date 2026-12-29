import { useQuery } from "@tanstack/react-query";

import { Dialog } from "@/components/dialog";
import { EmptyState } from "@/components/empty-state";
import { useCloseOnBack } from "@/components/use-close-on-back";

import { ScheduleDialog } from "../applications/_components/schedule-dialog";
import { fetchBoard, STATUS_ORDER } from "../applications/_lib/api";
import { LoadFailed, Loading } from "../jobs/_components/load-state";
import { retryServerError } from "../jobs/_lib/api";

export function ScheduleRegister({ userId, onClose }: { userId: number; onClose: () => void }) {
  const board = useQuery({
    queryKey: ["applications", "board"],
    queryFn: ({ signal }) => fetchBoard(signal),
    retry: retryServerError,
    staleTime: 0,
  });
  const [first, ...rest] = STATUS_ORDER.flatMap((status) => board.data?.[status] ?? []);
  useCloseOnBack(!first, onClose);

  if (first) {
    return <ScheduleDialog applications={[first, ...rest]} userId={userId} onClose={onClose} />;
  }

  return (
    <Dialog open onClose={onClose} title="일정 추가">
      {board.data ? (
        <EmptyState title="담은 공고가 없어요" />
      ) : board.error ? (
        <LoadFailed error={board.error} onRetry={board.refetch} />
      ) : (
        <Loading />
      )}
    </Dialog>
  );
}
