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
    return <StatusBadge tone="tone-danger" label="연결 안 됨 (오프라인)" />;
  }
  if (isPending) {
    return <StatusBadge tone="tone-neutral" label="확인 중" />;
  }
  if (isError || data?.status !== "UP") {
    return <StatusBadge tone="tone-danger" label="연결 안 됨" />;
  }
  return <StatusBadge tone="tone-success" label="연결됨" />;
}

type Tone = "tone-neutral" | "tone-success" | "tone-danger";

function StatusBadge({ tone, label }: { tone: Tone; label: string }) {
  return (
    <span role="status" className={`status ${tone}`}>
      서버 {label}
    </span>
  );
}
