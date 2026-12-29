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

/** 화면이 기다릴 수 있는 시간. 파일 올리기나 AI 분석처럼 오래 걸리는 요청에는 쓰지 않는다. */
export const QUICK_TIMEOUT_MS = 10_000;

/** 메일을 보내거나 다른 회사의 서버를 다녀오는 요청이 기다릴 수 있는 시간 */
export const SLOW_TIMEOUT_MS = 30_000;

export type RequestOptions = RequestInit & {
  /** 이 시간 안에 응답을 다 받지 못하면 그만두고 `TIMEOUT` 에러를 던진다. 없으면 끝까지 기다린다. */
  timeoutMs?: number;
  /** 성공 응답의 본문을 읽는 법. 파일을 받을 때만 "blob"을 넘긴다. */
  as?: "blob";
};

export const timeoutError = () =>
  new ApiError(0, "TIMEOUT", "서버가 답하지 않아요. 잠시 뒤에 다시 시도해 주세요.");

const networkError = () => new ApiError(0, "NETWORK_ERROR", "서버에 연결할 수 없습니다.");

/** 앞선 요청을 기다리다 그만두어 이 요청은 보내지도 않았다. */
export const notSentError = () =>
  new ApiError(0, "NOT_SENT", "서버가 답하지 않아요. 잠시 뒤에 다시 시도해 주세요.");

export function isNotSent(error: unknown) {
  return error instanceof ApiError && error.code === "NOT_SENT";
}

/** 보낸 뒤 답을 기다리다 그만둔 것인지. 서버에서는 처리됐을 수도 있다. */
export function isTimeout(error: unknown) {
  return error instanceof ApiError && error.code === "TIMEOUT";
}

/**
 * 요청을 한 번 보내고 공통 응답 형식을 읽는다. 화면에서는 로그인까지 챙기는 `apiFetch`(client.ts)를 쓴다.
 *
 * - 성공하면 `data`만 돌려주고, 본문이 없는 성공(204)은 `undefined`를 돌려준다.
 * - `as: "blob"`이면 성공한 본문을 그대로 `Blob`으로 돌려준다. 실패 응답은 똑같이 읽는다.
 * - 본문이 JSON 문자열이면 `Content-Type: application/json`을 붙인다. FormData, Blob 등은 fetch에 맡긴다.
 * - 요청을 취소하면(AbortSignal) 원래의 취소 예외를 그대로 던진다.
 */
export async function sendRequest<T>(
  path: string,
  { timeoutMs, as, ...init }: RequestOptions = {},
  accessToken: string | null = null,
): Promise<T> {
  if (timeoutMs === undefined) return send<T>(path, init, accessToken, as);

  const controller = new AbortController();
  const cancel = () => controller.abort(init.signal?.reason);
  if (init.signal?.aborted) cancel();
  init.signal?.addEventListener("abort", cancel);
  let timedOut = false;
  const timer = setTimeout(() => {
    timedOut = true;
    controller.abort();
  }, timeoutMs);
  try {
    return await send<T>(path, { ...init, signal: controller.signal }, accessToken, as);
  } catch (error) {
    if (timedOut && !init.signal?.aborted) {
      throw timeoutError();
    }
    throw error;
  } finally {
    clearTimeout(timer);
    init.signal?.removeEventListener("abort", cancel);
  }
}

async function send<T>(
  path: string,
  init: RequestInit,
  accessToken: string | null,
  as: RequestOptions["as"],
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
    throw networkError();
  }

  if (response.status === 204) {
    return undefined as T;
  }

  if (response.ok && as === "blob") {
    try {
      return (await response.blob()) as T;
    } catch (error) {
      if (init.signal?.aborted) {
        throw error;
      }
      throw networkError();
    }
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
