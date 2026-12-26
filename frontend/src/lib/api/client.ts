import { getAccessToken, renewAccessToken } from "@/lib/auth/token";

import { ApiError, type RequestOptions, sendRequest } from "./request";

export { ApiError };

/**
 * 서버를 부르는 공통 함수. 경로는 `/api/v1` 뒤쪽만 넘긴다. 예: `apiFetch("/health")`
 *
 * - 성공하면 `data`만, 본문이 없는 성공(204)은 `undefined`를 돌려준다. 실패하면 `ApiError`를 던진다.
 * - 로그인했으면 Access 토큰을 붙인다. 만료됐으면 한 번만 다시 받아 같은 요청을 다시 보낸다.
 * - 새로고침 직후에는 로그인을 되살릴 때까지 기다렸다가 보낸다. 로그인 전의 응답을 받지 않으려는 것이다.
 * - 서버가 답하지 않을 때 그만두려면 `timeoutMs`를 넘긴다.
 */
export async function apiFetch<T>(path: string, init: RequestOptions = {}): Promise<T> {
  const accessToken = await getAccessToken();
  try {
    return await sendRequest<T>(path, init, accessToken);
  } catch (error) {
    if (!accessToken || !isTokenRejected(error)) {
      throw error;
    }
  }
  const renewed = await renewAccessToken(accessToken);
  return sendRequest<T>(path, init, renewed);
}

function isTokenRejected(error: unknown) {
  return (
    error instanceof ApiError && (error.code === "TOKEN_EXPIRED" || error.code === "INVALID_TOKEN")
  );
}
