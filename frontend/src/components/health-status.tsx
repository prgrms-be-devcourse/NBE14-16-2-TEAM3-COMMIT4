"use client";

import { useQuery } from "@tanstack/react-query";

import { apiFetch } from "@/lib/api/client";

type Health = {
  status: string;
};

/** 백엔드 `/api/v1/health`를 불러 연결 상태를 보여 준다. */
export function HealthStatus() {
  const { data, isPending, isPaused, isError } = useQuery({
    queryKey: ["health"],
    queryFn: () => apiFetch<Health | null>("/health"),
  });

  // 인터넷이 끊기면 TanStack Query가 요청을 멈춰 둔다(isPending과 isPaused가 함께 참).
  if (isPaused) {
    return <StatusBadge color="bg-red-500" label="연결 안 됨 (오프라인)" />;
  }
  if (isPending) {
    return <StatusBadge color="bg-zinc-400" label="확인 중" />;
  }
  if (isError || data?.status !== "UP") {
    return <StatusBadge color="bg-red-500" label="연결 안 됨" />;
  }
  return <StatusBadge color="bg-green-500" label="연결됨" />;
}

function StatusBadge({ color, label }: { color: string; label: string }) {
  return (
    <span
      role="status"
      className="inline-flex items-center gap-2 rounded-full border border-zinc-200 px-3 py-1"
    >
      <span aria-hidden className={`size-2.5 rounded-full ${color}`} />
      서버 {label}
    </span>
  );
}
