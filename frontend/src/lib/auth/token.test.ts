// @vitest-environment jsdom
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";

import type * as Client from "@/lib/api/client";

import type { SessionUser } from "./session";
import type * as Token from "./token";

const USER: SessionUser = { id: 1, email: "a@b.c", nickname: "지원", careerProfileFilled: false };
const jwt = (sub: number, n = 0) => `h.${btoa(JSON.stringify({ sub: String(sub), n }))}.s`;
const OLD = jwt(1, 1);
const NEW = jwt(1, 2);

type Reply = { status: number; data?: unknown; code?: string };
const ok = (data: unknown): Reply => ({ status: 200, data });
const fail = (status: number, code: string): Reply => ({ status, code });

let calls: { path: string; token: string | null }[];
let reply: (path: string, token: string | null) => Reply | Promise<Reply>;
let token: typeof Token;
let apiFetch: typeof Client.apiFetch;
let changes: (SessionUser | null)[];

beforeEach(async () => {
  calls = [];
  changes = [];
  vi.stubGlobal("fetch", async (url: string, init: RequestInit) => {
    const path = new URL(url).pathname.replace("/api/v1", "");
    const sent = new Headers(init.headers).get("Authorization")?.replace("Bearer ", "") ?? null;
    calls.push({ path, token: sent });
    const { status, data, code } = await reply(path, sent);
    const body = code ? { error: { code, message: code } } : { success: true, data };
    return new Response(JSON.stringify(body), { status });
  });
  // 토큰은 모듈의 변수에 있으므로 테스트마다 새로 불러온다.
  vi.resetModules();
  token = await import("./token");
  ({ apiFetch } = await import("@/lib/api/client"));
  token.onSessionChange((user) => changes.push(user));
});

afterEach(() => vi.unstubAllGlobals());

const refreshCount = () => calls.filter(({ path }) => path === "/auth/token/refresh").length;

describe("새로고침 뒤 되살리기", () => {
  it("되살릴 때까지 다른 요청을 보내지 않고, 되살린 토큰을 붙인다", async () => {
    reply = (path) =>
      path === "/auth/token/refresh"
        ? ok({ accessToken: OLD })
        : ok(path === "/users/me" ? { ...USER, phoneNumber: "010-0000-0000" } : "목록");

    const restored = token.restoreSession();
    const list = apiFetch("/postings");
    expect(await restored).toEqual(USER);
    expect(await list).toBe("목록");
    void token.restoreSession();
    expect(calls).toEqual([
      { path: "/auth/token/refresh", token: null },
      { path: "/users/me", token: OLD },
      { path: "/postings", token: OLD },
    ]);
  });

  it("되살리지 못하면 로그인 전으로 보고 토큰 없이 보낸다", async () => {
    reply = (path) => (path === "/postings" ? ok("목록") : fail(401, "INVALID_REFRESH_TOKEN"));
    expect(await token.restoreSession()).toBeNull();
    expect(await apiFetch("/postings")).toBe("목록");
    expect(calls.at(-1)).toEqual({ path: "/postings", token: null });
  });
});

describe("토큰이 만료됐을 때", () => {
  beforeEach(() => {
    token.startSession({ accessToken: OLD, user: USER });
    changes = [];
  });
  const expiredUnless = (good: string) => (sent: string | null) =>
    sent === good ? ok("성공") : fail(401, "TOKEN_EXPIRED");

  it("한 번만 다시 받아 함께 보낸 요청을 모두 다시 보낸다", async () => {
    reply = (path, sent) =>
      path === "/auth/token/refresh" ? ok({ accessToken: NEW }) : expiredUnless(NEW)(sent);
    expect(await Promise.all([apiFetch("/a"), apiFetch("/b"), apiFetch("/c")])).toEqual([
      "성공",
      "성공",
      "성공",
    ]);
    expect(refreshCount()).toBe(1);
    expect(changes).toEqual([]);
  });

  it("새 토큰도 거절되면 되풀이하지 않는다", async () => {
    reply = (path) =>
      path === "/auth/token/refresh" ? ok({ accessToken: NEW }) : fail(401, "TOKEN_EXPIRED");
    await expect(apiFetch("/a")).rejects.toMatchObject({ code: "TOKEN_EXPIRED" });
    expect(calls).toHaveLength(3);
  });

  it("더 이어 갈 수 없으면 로그아웃한다", async () => {
    reply = (path) =>
      fail(401, path === "/auth/token/refresh" ? "INVALID_REFRESH_TOKEN" : "TOKEN_EXPIRED");
    await expect(apiFetch("/a")).rejects.toMatchObject({ code: "INVALID_REFRESH_TOKEN" });
    expect(changes).toEqual([null]);
    expect(await token.getAccessToken()).toBeNull();
  });

  it("서버가 잠깐 안 되는 것이면 로그아웃하지 않는다", async () => {
    reply = (path) =>
      path === "/auth/token/refresh" ? fail(503, "UNAVAILABLE") : fail(401, "TOKEN_EXPIRED");
    await expect(apiFetch("/a")).rejects.toMatchObject({ code: "UNAVAILABLE" });
    expect(changes).toEqual([]);
  });

  it("다른 탭에서 다른 계정으로 로그인했으면 그 계정으로 바꾸고 하던 요청은 보내지 않는다", async () => {
    const other = { ...USER, id: 2 };
    reply = (path) => {
      if (path === "/auth/token/refresh") return ok({ accessToken: jwt(2) });
      return path === "/users/me" ? ok(other) : fail(401, "TOKEN_EXPIRED");
    };
    await expect(apiFetch("/delete")).rejects.toMatchObject({ code: "SESSION_CHANGED" });
    expect(changes).toEqual([other]);
    expect(calls.filter(({ path }) => path === "/delete")).toHaveLength(1);
  });

  it("다시 받는 사이에 로그아웃했으면 되살아나지 않는다", async () => {
    reply = (path) => {
      if (path !== "/auth/token/refresh") return fail(401, "TOKEN_EXPIRED");
      token.endSession();
      return ok({ accessToken: NEW });
    };
    await expect(apiFetch("/a")).rejects.toMatchObject({ code: "SESSION_CHANGED" });
    expect(await token.getAccessToken()).toBeNull();
  });
});
