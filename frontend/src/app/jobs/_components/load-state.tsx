// 불러오는 중과 실패했을 때의 모습. 목록과 상세가 함께 쓴다.

export function Loading() {
  return (
    <div className="empty" role="status" aria-label="불러오는 중">
      <div className="spinner" />
    </div>
  );
}

export function LoadFailed({ error, onRetry }: { error: Error; onRetry: () => void }) {
  return (
    <div className="empty">
      <b>{error.message}</b>
      <button type="button" className="btn" onClick={onRetry}>
        다시 시도
      </button>
    </div>
  );
}
