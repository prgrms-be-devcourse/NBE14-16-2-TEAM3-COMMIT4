import type { FieldError } from "./types";

// 서버 주소. 빌드할 때 값이 박히므로 배포 환경마다 빌드 전에 넣는다.
const API_BASE_URL = process.env.NEXT_PUBLIC_API_BASE_URL ?? "http://localhost:8080";
const API_PREFIX = "/api/v1";

/**
 * 서버가 실패 응답을 주었거나, 응답 모양이 이상하거나, 서버에 닿지 못했을 때 던지는 에러.
 *
 * `code`로 분기하고 `message`는 화면에 그대로 띄워도 된다(API 명세 0-4).
 */
export class ApiError extends Error {
  constructor(
    readonly status: number,
    readonly code: string,
    message: string,
    readonly fieldErrors: FieldError[] = [],
    readonly details: Record<string, unknown> = {},
  ) {
    super(message);
    this.name = "ApiError";
  }
}

/**
 * 요청을 한 번 보내고 공통 응답 형식을 읽는다. 화면에서는 로그인까지 챙기는 `apiFetch`(client.ts)를 쓴다.
 *
 * - 성공하면 `data`만 돌려주고, 본문이 없는 성공(204)은 `undefined`를 돌려준다.
 * - 본문이 JSON 문자열이면 `Content-Type: application/json`을 붙인다. FormData, Blob 등은 fetch에 맡긴다.
 * - 요청을 취소하면(AbortSignal) 원래의 취소 예외를 그대로 던진다.
 */
export async function sendRequest<T>(
  path: string,
  init: RequestInit = {},
  accessToken: string | null = null,
): Promise<T> {
  const headers = new Headers(init.headers);
  if (accessToken) {
    headers.set("Authorization", `Bearer ${accessToken}`);
  }
  if (typeof init.body === "string" && !headers.has("Content-Type")) {
    headers.set("Content-Type", "application/json");
  }

  let response: Response;
  try {
    response = await fetch(`${API_BASE_URL}${API_PREFIX}${path}`, {
      ...init,
      headers,
      credentials: "include",
    });
  } catch (error) {
    if (init.signal?.aborted) {
      throw error;
    }
    throw new ApiError(0, "NETWORK_ERROR", "서버에 연결할 수 없습니다.");
  }

  if (response.status === 204) {
    return undefined as T;
  }

  let body: unknown = null;
  try {
    body = await response.json();
  } catch (error) {
    if (init.signal?.aborted) {
      throw error;
    }
  }

  if (!response.ok) {
    // 실패 응답: { error: { code, message, details?, fieldErrors? } }
    const error = isObject(body) && isObject(body.error) ? body.error : null;
    throw new ApiError(
      response.status,
      typeof error?.code === "string" ? error.code : "UNKNOWN_ERROR",
      typeof error?.message === "string" ? error.message : "요청을 처리하지 못했습니다.",
      toFieldErrors(error?.fieldErrors),
      isObject(error?.details) ? error.details : {},
    );
  }

  if (!isObject(body) || body.success !== true || !("data" in body)) {
    throw new ApiError(response.status, "INVALID_RESPONSE", "서버 응답을 읽을 수 없습니다.");
  }

  return body.data as T;
}

function isObject(value: unknown): value is Record<string, unknown> {
  return typeof value === "object" && value !== null && !Array.isArray(value);
}

function toFieldErrors(value: unknown): FieldError[] {
  if (!Array.isArray(value)) {
    return [];
  }
  return value.filter(
    (item): item is FieldError =>
      isObject(item) && typeof item.field === "string" && typeof item.reason === "string",
  );
}
