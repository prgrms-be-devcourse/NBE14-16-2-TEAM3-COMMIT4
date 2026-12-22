import type { ApiResponse, ErrorResponse, FieldError } from "./types";

// 서버 주소. 빌드할 때 값이 박히므로 배포 환경마다 빌드 전에 넣는다.
const API_BASE_URL = process.env.NEXT_PUBLIC_API_BASE_URL ?? "http://localhost:8080";
const API_PREFIX = "/api/v1";

/** 서버가 실패 응답을 주었거나 서버에 닿지 못했을 때 던지는 에러. */
export class ApiError extends Error {
  constructor(
    readonly status: number,
    readonly code: string,
    message: string,
    readonly errors: FieldError[] = [],
  ) {
    super(message);
    this.name = "ApiError";
  }
}

/**
 * 서버를 부르는 공통 함수. 경로는 `/api/v1` 뒤쪽만 넘긴다. 예: `apiFetch("/health")`
 *
 * 성공하면 `data`만 돌려주고, 본문이 없는 성공(204)은 `undefined`를 돌려준다.
 */
export async function apiFetch<T>(path: string, init: RequestInit = {}): Promise<T> {
  const headers = new Headers(init.headers);
  if (init.body !== undefined && !(init.body instanceof FormData) && !headers.has("Content-Type")) {
    headers.set("Content-Type", "application/json");
  }

  let response: Response;
  try {
    response = await fetch(`${API_BASE_URL}${API_PREFIX}${path}`, {
      ...init,
      headers,
      credentials: "include",
    });
  } catch {
    throw new ApiError(0, "NETWORK_ERROR", "서버에 연결할 수 없습니다.");
  }

  if (response.status === 204) {
    return undefined as T;
  }

  const body: unknown = await response.json().catch(() => null);

  if (!response.ok) {
    const error = body as Partial<ErrorResponse> | null;
    throw new ApiError(
      response.status,
      error?.code ?? "UNKNOWN_ERROR",
      error?.message ?? "요청을 처리하지 못했습니다.",
      error?.errors ?? [],
    );
  }

  return (body as ApiResponse<T>).data;
}
