import { ApiError, sendRequest } from "@/lib/api/request";

import type { SessionUser } from "./session";

/**
 * Access 토큰과 로그인 이어 가기.
 *
 * 토큰은 이 파일의 변수에만 둔다. localStorage에 두면 화면에 끼어든 스크립트가 읽을 수 있다.
 * 새로고침하면 사라지므로, 브라우저가 들고 있는 Refresh 쿠키로 다시 받는다(명세 1-4).
 */
let accessToken: string | null = null;
let restoring: Promise<SessionUser | null> | null = null;
let renewing: Promise<string> | null = null;
let notify: (user: SessionUser | null) => void = () => {};

/** 로그인한 회원이 바뀌면 알려 준다. `SessionKeeper`만 쓴다. */
export function onSessionChange(listener: (user: SessionUser | null) => void) {
  notify = listener;
  return () => {
    if (notify === listener) notify = () => {};
  };
}

/** 로그인이나 가입 응답으로 로그인한 상태를 만든다. */
export function startSession(login: { accessToken: string; user: SessionUser }) {
  accessToken = login.accessToken;
  notify(toSessionUser(login.user));
}

/** 이 화면에서 로그인을 끝낸다. 서버의 Refresh 토큰은 지우지 않는다. */
export function endSession() {
  accessToken = null;
  notify(null);
}

/** 새로고침 뒤에 로그인을 되살린다. 되살리지 못하면 null. 여러 번 불러도 한 번만 한다. */
export function restoreSession(): Promise<SessionUser | null> {
  restoring ??= (async () => {
    try {
      const token = await requestAccessToken();
      const user = await requestUser(token);
      accessToken = token;
      return user;
    } catch {
      return null;
    }
  })();
  return restoring;
}

/** 지금 쓸 토큰. 로그인을 되살리는 중이면 끝날 때까지 기다린다. */
export async function getAccessToken(): Promise<string | null> {
  await restoring;
  return accessToken;
}

/**
 * 서버가 받아 주지 않은 토큰을 새 토큰으로 바꾼다. 여러 요청이 함께 불러도 한 번만 받는다.
 * 더 이어 갈 수 없으면 로그아웃한 상태로 바꾸고 에러를 던진다.
 */
export async function renewAccessToken(rejected: string): Promise<string> {
  if (accessToken !== rejected) {
    // 기다리는 사이에 다른 요청이 새로 받았거나, 로그아웃했거나, 다른 계정으로 로그인했다.
    if (accessToken && userIdOf(accessToken) === userIdOf(rejected)) return accessToken;
    throw sessionChanged();
  }
  renewing ??= renew(rejected).finally(() => {
    renewing = null;
  });
  return renewing;
}

async function renew(rejected: string): Promise<string> {
  let token: string;
  try {
    token = await requestAccessToken();
  } catch (error) {
    const signedOut = error instanceof ApiError && error.status === 401;
    if (signedOut && accessToken === rejected) endSession();
    throw error;
  }
  if (accessToken !== rejected) throw sessionChanged();
  if (userIdOf(token) !== userIdOf(rejected)) {
    // 다른 탭에서 다른 계정으로 로그인했다. 앞사람이 하려던 일을 새 계정으로 하지 않는다.
    startSession({ accessToken: token, user: await requestUser(token) });
    throw sessionChanged();
  }
  accessToken = token;
  return token;
}

async function requestAccessToken() {
  const data = await sendRequest<{ accessToken: string }>("/auth/token/refresh", {
    method: "POST",
  });
  return data.accessToken;
}

async function requestUser(token: string) {
  return toSessionUser(await sendRequest<SessionUser>("/users/me", {}, token));
}

/** 내 계정 응답(명세 1-10)에는 휴대폰 번호 같은 값도 있어서 필요한 것만 고른다. */
function toSessionUser({ id, email, nickname, careerProfileFilled }: SessionUser): SessionUser {
  return { id, email, nickname, careerProfileFilled };
}

function sessionChanged() {
  return new ApiError(401, "SESSION_CHANGED", "로그인한 계정이 바뀌었어요. 다시 시도해 주세요.");
}

/** 토큰의 주인. 서버가 확인한 값이 아니므로 계정이 바뀌었는지 볼 때만 쓴다. */
function userIdOf(token: string): string | null {
  try {
    const payload = token.split(".")[1].replaceAll("-", "+").replaceAll("_", "/");
    return JSON.parse(atob(payload)).sub ?? null;
  } catch {
    return null;
  }
}
