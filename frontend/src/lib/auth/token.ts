import {
  ApiError,
  isNotSent,
  isTimeout,
  notSentError,
  QUICK_TIMEOUT_MS,
  sendRequest,
  SLOW_TIMEOUT_MS,
} from "@/lib/api/request";

import type { SessionUser } from "./session";

/**
 * Access 토큰과 로그인 이어 가기.
 *
 * 토큰은 이 파일의 변수에만 둔다. localStorage에 두면 화면에 끼어든 스크립트가 읽을 수 있다.
 * 새로고침하면 사라지므로, 브라우저가 들고 있는 Refresh 쿠키로 다시 받는다(명세 1-4).
 */
let accessToken: string | null = null;
/** 이 시각이 지나면 보내기 전에 새로 받는다. */
let renewAt = Infinity;
/** 서버에 닿지 못해 되살리기를 끝내지 못했다. 로그인이 끝난 것인지 아직 모른다. */
let restoreInterrupted = false;
let restoreRetries = 0;
let restoreTimer: ReturnType<typeof setTimeout> | undefined;
let restoring: Promise<SessionUser | null> | null = null;
let renewing: Promise<string> | null = null;
/** Refresh 쿠키를 바꾸거나 지우는 요청. 끝날 때까지 토큰을 새로 받지 않는다. */
let changingCookie: Promise<unknown> | null = null;
/** 지금 로그인한 회원 */
let currentUser: SessionUser | null = null;
/** 로그인하거나 로그아웃할 때마다 올린다. 기다리는 사이에 바뀌었는지 볼 때 쓴다. */
let sessionNo = 0;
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
  setToken(login.accessToken);
  currentUser = toSessionUser(login.user);
  sessionNo += 1;
  finishRestoring();
  notify(currentUser);
}

/** 이 화면에서 로그인을 끝낸다. 서버의 Refresh 토큰은 지우지 않는다. */
export function endSession() {
  accessToken = null;
  currentUser = null;
  sessionNo += 1;
  notify(null);
}

/** 서버에서도 로그아웃한다(명세 1-5). 실패하면 로그인한 채로 두고 에러를 던진다. */
export async function signOut() {
  await changeCookie(() =>
    sendRequest<void>("/auth/logout", {
      method: "POST",
      timeoutMs: QUICK_TIMEOUT_MS,
    }),
  );
  endSession();
}

/**
 * Refresh 쿠키를 바꾸거나 지우는 요청을 토큰 새로 받기와 겹치지 않게 보낸다.
 * 겹치면 늦게 온 쪽의 쿠키가 남아, 로그아웃한 사람이 되살아나거나 비밀번호를 바꾼 사람이 로그아웃된다.
 *
 * `send`에서 `apiFetch`를 쓰면 서로 기다려 멈추므로 `sendRequest`를 쓴다.
 */
export async function changeCookie<T>(send: () => Promise<T>): Promise<T> {
  const before = changingCookie;
  const change = (async () => {
    await before?.catch(() => {});
    // 답이 없는데 그냥 보내면 늦게 온 쿠키가 덮을 수 있으므로, 오래 걸리면 실패로 알린다.
    if (refreshing) await within(refreshing.catch(() => {}));
    return send();
  })();
  changingCookie = change;
  try {
    return await change;
  } finally {
    if (changingCookie === change) changingCookie = null;
  }
}

/**
 * 로그인이나 가입 요청을 보낸다. 새 Refresh 쿠키를 받으므로 앞선 로그인을 되살리는 일을 먼저 끝낸다.
 * 두면 늦게 온 앞사람의 응답이 방금 로그인한 사람을 앞사람으로 바꾼다.
 *
 * 끊은 뒤 로그인에 실패하면 앞사람은 새 쿠키를 잃어 로그아웃될 수 있다. 계정이 바뀌는 것보다 나아서 그대로 둔다.
 */
export async function requestLogin<T>(path: string, init: RequestInit): Promise<T> {
  if (!refreshLate) await restoring;
  while (refreshing) {
    cancelRefresh();
    await refreshing.catch(() => {});
  }
  return changeCookie(() => sendRequest<T>(path, { ...init, timeoutMs: SLOW_TIMEOUT_MS }));
}

/** 새로 받지 않고 지금 있는 그대로의 토큰. `changeCookie` 안에서만 쓴다. 그 밖에는 `getAccessToken`. */
export const currentAccessToken = () => accessToken;

/** 줄 서 있던 일을 시작하기 전에 부른다. 그사이 로그아웃했거나 다른 사람이 로그인했으면 에러를 던진다. */
export function requireSameUser(userId: number) {
  if (currentUser?.id !== userId) throw sessionChanged();
}

export function isSessionChanged(error: unknown) {
  return error instanceof ApiError && error.code === SESSION_CHANGED;
}

/** 새로고침 뒤에 로그인을 되살린다. 되살리지 못하면 null. 여러 번 불러도 한 번만 한다. */
export function restoreSession(): Promise<SessionUser | null> {
  restoring ??= restore();
  return restoring;
}

/** 되살리기를 저절로 다시 하기까지 기다리는 시간. 다 쓰면 다음 요청이나 인터넷이 다시 연결될 때를 기다린다. */
const RESTORE_RETRY_MS = [10_000, 30_000, 60_000];

function finishRestoring() {
  restoreInterrupted = false;
  restoreRetries = 0;
  clearTimeout(restoreTimer);
}

/** 예약은 하나만 둔다. 요청이 많아도 되살리기가 여러 갈래로 늘지 않게 한다. */
function scheduleRestore() {
  clearTimeout(restoreTimer);
  const delay = RESTORE_RETRY_MS[restoreRetries];
  if (delay === undefined) return;
  restoreTimer = setTimeout(() => {
    restoreRetries += 1;
    void getAccessToken().catch(() => {});
  }, delay);
}

/** 인터넷이 다시 연결됐을 때 부른다. 멈춘 되살리기가 있으면 처음부터 다시 해 본다. */
export function retryRestore() {
  if (!restoreInterrupted) return;
  restoreRetries = 0;
  void getAccessToken().catch(() => {});
}

/** 기다리는 사이에 로그인하거나 로그아웃했으면 받은 것을 버리고 지금의 회원을 돌려준다. */
async function restore(): Promise<SessionUser | null> {
  const startedIn = sessionNo;
  try {
    const token = await requestAccessToken();
    const user = await requestUser(token);
    if (sessionNo !== startedIn) return currentUser;
    setToken(token);
    currentUser = user;
    finishRestoring();
    return user;
  } catch (error) {
    if (sessionNo !== startedIn) return currentUser;
    if (isSignedOut(error)) {
      finishRestoring();
    } else {
      restoreInterrupted = true;
      scheduleRestore();
    }
    return null;
  }
}

/** 서버에 닿지 못해 멈춘 되살리기를 다시 한다. */
async function resumeRestore() {
  const startedIn = sessionNo;
  const user = await restore();
  if (user && sessionNo === startedIn) notify(user);
  return user;
}

/**
 * 지금 쓸 토큰. 로그인을 되살리는 중이면 끝날 때까지 기다린다.
 *
 * 만료가 가까우면 먼저 새로 받는다. 공고 목록 같은 공개 API는 만료된 토큰을 받아도 거절하지 않고
 * 로그인 전의 내용을 주므로, 거절당한 뒤에 받으면 늦다.
 */
export async function getAccessToken(): Promise<string | null> {
  await restoring;
  if (restoreInterrupted) {
    restoreInterrupted = false;
    restoring = resumeRestore();
  }
  await restoring;
  if (accessToken && Date.now() >= renewAt) {
    try {
      return await renewAccessToken(accessToken);
    } catch (error) {
      // 로그인이 끝났으면 로그인 전으로 보낸다. 그 밖에는 잘못된 내용을 보여 주지 않게 에러를 알린다.
      if (!isSignedOut(error) || accessToken) throw error;
    }
  }
  return accessToken;
}

/**
 * 서버가 받아 주지 않은 토큰을 새 토큰으로 바꾼다. 여러 요청이 함께 불러도 한 번만 받는다.
 * 더 이어 갈 수 없으면 로그아웃한 상태로 바꾸고 에러를 던진다.
 */
export async function renewAccessToken(rejected: string): Promise<string> {
  while (changingCookie) await changingCookie.catch(() => {});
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
    if (isSignedOut(error) && accessToken === rejected) endSession();
    throw error;
  }
  if (accessToken !== rejected) throw sessionChanged();
  if (userIdOf(token) !== userIdOf(rejected)) {
    // 다른 탭에서 다른 계정으로 로그인했다. 앞사람이 하려던 일을 새 계정으로 하지 않는다.
    const user = await requestUser(token);
    if (accessToken === rejected) startSession({ accessToken: token, user });
    throw sessionChanged();
  }
  setToken(token);
  return token;
}

const RENEW_EARLY_MS = 60_000;

function setToken(token: string) {
  accessToken = token;
  // 이 기기의 시계가 틀릴 수 있어서 만료 시각이 아니라 받은 때부터 남은 시간으로 잰다.
  const { iat, exp } = readPayload(token);
  renewAt = iat && exp ? Date.now() + (exp - iat) * 1000 - RENEW_EARLY_MS : Infinity;
}

function isSignedOut(error: unknown) {
  return error instanceof ApiError && error.status === 401;
}

/** `QUICK_TIMEOUT_MS`까지만 기다린다. 요청 자체는 끊지 않는다. */
function within<T>(work: Promise<T>): Promise<T> {
  let timer: ReturnType<typeof setTimeout>;
  const limit = new Promise<never>((_, reject) => {
    timer = setTimeout(() => reject(notSentError()), QUICK_TIMEOUT_MS);
  });
  return Promise.race([work, limit]).finally(() => clearTimeout(timer));
}

/** 보내 둔 토큰 새로 받기 */
let refreshing: Promise<string> | null = null;
let cancelRefresh = () => {};
/** 기다리기를 이미 한 번 그만두었다. */
let refreshLate = false;

// 다른 모든 요청이 이 둘을 기다린다. 답이 없으면 로그인 없이 보는 화면까지 멈추므로 시간을 정해 둔다.
//
// 토큰 새로 받기는 기다리기만 그만두고 끊지는 않는다. 서버는 이미 토큰을 바꿨을 수 있어서, 끊으면 새 쿠키를
// 잃고 옛 쿠키는 10초 뒤 못 쓰게 되어 로그아웃된다. 다시 부르면 보내 둔 요청을 이어서 기다린다.
async function requestAccessToken(): Promise<string> {
  while (changingCookie) await changingCookie.catch(() => {});
  if (!refreshing) {
    const controller = new AbortController();
    const request = refresh(controller.signal).finally(() => {
      if (refreshing === request) refreshing = null;
    });
    request.catch(() => {}); // 기다리는 곳이 없을 때 실패해도 된다.
    refreshing = request;
    refreshLate = false;
    cancelRefresh = () => controller.abort();
  }
  try {
    return await within(refreshing);
  } catch (error) {
    if (isNotSent(error)) refreshLate = true;
    throw asNotSent(error);
  }
}

async function refresh(signal: AbortSignal) {
  const data = await sendRequest<{ accessToken: string }>("/auth/token/refresh", {
    method: "POST",
    timeoutMs: SLOW_TIMEOUT_MS,
    signal,
  });
  return data.accessToken;
}

async function requestUser(token: string) {
  try {
    const user = await sendRequest<SessionUser>(
      "/users/me",
      { timeoutMs: QUICK_TIMEOUT_MS },
      token,
    );
    return toSessionUser(user);
  } catch (error) {
    throw asNotSent(error);
  }
}

/** 토큰을 준비하다 시간을 넘긴 것이다. 하려던 일은 보내지도 않았다. */
const asNotSent = (error: unknown) => (isTimeout(error) ? notSentError() : error);

/** 내 계정 응답(명세 1-10)에는 휴대폰 번호 같은 값도 있어서 필요한 것만 고른다. */
function toSessionUser(user: SessionUser): SessionUser {
  const { id, email, nickname, careerProfileFilled, theme } = user;
  return { id, email, nickname, careerProfileFilled, theme };
}

const SESSION_CHANGED = "SESSION_CHANGED";

function sessionChanged() {
  return new ApiError(401, SESSION_CHANGED, "로그인한 계정이 바뀌었어요. 다시 시도해 주세요.");
}

const userIdOf = (token: string) => readPayload(token).sub ?? null;

/** 토큰의 내용. 서버가 확인한 값이 아니므로 언제 새로 받을지, 계정이 바뀌었는지 볼 때만 쓴다. */
function readPayload(token: string): { sub?: string; iat?: number; exp?: number } {
  try {
    return JSON.parse(atob(token.split(".")[1].replaceAll("-", "+").replaceAll("_", "/")));
  } catch {
    return {};
  }
}
