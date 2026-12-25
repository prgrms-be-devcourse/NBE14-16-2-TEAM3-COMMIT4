import { EmptyState } from "@/components/empty-state";

/** 서버의 값을 아직 받지 못했을 때 탭에 보여 줄 것 */
export function PaneState({ error, onRetry }: { error: Error | null; onRetry: () => void }) {
  if (!error) {
    return (
      <div className="empty" role="status" aria-label="불러오는 중">
        <div className="spinner" />
      </div>
    );
  }
  return (
    <EmptyState title="불러오지 못했어요" description={error.message}>
      <button type="button" className="btn sm" onClick={onRetry}>
        다시 시도
      </button>
    </EmptyState>
  );
}
