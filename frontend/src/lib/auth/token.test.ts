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
    const { status, data, code } = await Promise.race([
      reply(path, sent),
      new Promise<never>((_, reject) =>
        init.signal?.addEventListener("abort", () => reject(init.signal?.reason)),
      ),
    ]);
    const body = code ? { error: { code, message: code } } : { success: true, data };
    return new Response(status === 204 ? null : JSON.stringify(body), { status });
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

describe("서버에 닿지 못했을 때", () => {
  it("되살리기를 다음 요청에서 다시 한다", async () => {
    let down = true;
    reply = (path) => {
      if (path === "/auth/token/refresh")
        return down ? fail(503, "UNAVAILABLE") : ok({ accessToken: OLD });
      return ok(path === "/users/me" ? USER : "목록");
    };
    expect(await token.restoreSession()).toBeNull();
    down = false;
    await Promise.all([apiFetch("/a"), apiFetch("/b")]);
    expect(changes).toEqual([USER]);
    expect(refreshCount()).toBe(2);
    expect(calls.slice(-2).map((call) => call.token)).toEqual([OLD, OLD]);
  });
});

describe("서버가 오래 멈췄을 때", () => {
  beforeEach(() => void vi.useFakeTimers());
  afterEach(() => void vi.useRealTimers());
  const HOUR = 60 * 60 * 1000;

  it("저절로는 세 번만 다시 하고, 다음 요청이나 인터넷이 연결될 때 이어서 한다", async () => {
    let down = true;
    reply = (path) => {
      if (path === "/auth/token/refresh") {
        return down ? fail(503, "SERVICE_UNAVAILABLE") : ok({ accessToken: OLD });
      }
      return ok(path === "/users/me" ? USER : "목록");
    };
    await token.restoreSession();
    await vi.advanceTimersByTimeAsync(HOUR);
    expect(refreshCount()).toBe(4);

    await apiFetch("/postings");
    await vi.advanceTimersByTimeAsync(HOUR);
    expect(refreshCount()).toBe(5);

    down = false;
    token.retryRestore();
    await vi.advanceTimersByTimeAsync(0);
    expect(changes).toEqual([USER]);
    await vi.advanceTimersByTimeAsync(HOUR);
    expect(refreshCount()).toBe(6);
  });

  it("그사이 다른 요청이 여러 번 있어도 예약은 하나다", async () => {
    reply = (path) =>
      path === "/auth/token/refresh" ? fail(503, "SERVICE_UNAVAILABLE") : ok("목록");
    await token.restoreSession();
    for (let i = 0; i < 5; i += 1) await apiFetch("/postings");
    expect(refreshCount()).toBe(6);
    await vi.advanceTimersByTimeAsync(HOUR);
    expect(refreshCount()).toBe(9);
  });

  it("답하지 않으면 기다리기를 그만두고 다른 요청을 보낸다", async () => {
    reply = (path) => (path === "/auth/token/refresh" ? new Promise<never>(() => {}) : ok("목록"));
    void token.restoreSession();
    let list: unknown;
    void apiFetch("/postings").then((data) => (list = data));
    await vi.advanceTimersByTimeAsync(30_000);
    expect(list).toBe("목록");
    await vi.advanceTimersByTimeAsync(HOUR);
    expect(refreshCount()).toBeLessThanOrEqual(6);
  });

  it("처음 되살리기를 함께 기다린 요청은 다시 기다리지 않고 보낸다", async () => {
    reply = (path) => (path === "/postings" ? ok("목록") : new Promise<never>(() => {}));
    const start = Date.now();
    let sentAt = Infinity;
    void token.restoreSession();
    void apiFetch("/postings").then(() => (sentAt = Date.now() - start));
    await vi.advanceTimersByTimeAsync(40_000);
    expect(sentAt).toBeLessThan(11_000);
  });

  it("늦은 요청을 끊지 않고 하나만 두어, 새 쿠키를 잃고 로그아웃되지 않게 한다", async () => {
    reply = async (path) => {
      if (path !== "/auth/token/refresh") return ok(USER);
      await new Promise((resolve) => setTimeout(resolve, 25_000));
      return ok({ accessToken: OLD });
    };
    expect(
      await Promise.all([token.restoreSession(), vi.advanceTimersByTimeAsync(11_000)]),
    ).toEqual([null, expect.anything()]);
    await vi.advanceTimersByTimeAsync(20_000);
    expect(refreshCount()).toBe(1);
    expect(changes).toEqual([USER]);
  });

  it.each([12_000, 21_000])(
    "앞사람의 늦은 응답이 그사이(%dms) 로그인한 사람을 바꾸지 않는다",
    async (loginAt) => {
      const other = { ...USER, id: 2 };
      reply = async (path) => {
        if (path === "/users/me") return ok(USER);
        if (path === "/auth/login") return ok({ accessToken: jwt(2), user: other });
        await new Promise((resolve) => setTimeout(resolve, 25_000));
        return ok({ accessToken: OLD });
      };
      void token.restoreSession();
      await vi.advanceTimersByTimeAsync(loginAt);
      const { login } = await import("@/app/(auth)/_lib/api");
      void login({ email: "b@b.c", password: "x" }).then(token.startSession);
      await vi.advanceTimersByTimeAsync(HOUR);
      expect(changes).toEqual([other]);
      expect(() => token.requireSameUser(2)).not.toThrow();
      expect(refreshCount()).toBe(1);
    },
  );

  it("앞사람의 회원 정보가 늦게 와도 그사이 로그인한 사람을 바꾸지 않는다", async () => {
    const other = { ...USER, id: 2 };
    reply = async (path) => {
      if (path === "/auth/login") return ok({ accessToken: jwt(2), user: other });
      await new Promise((resolve) => setTimeout(resolve, path === "/users/me" ? 6_000 : 25_000));
      return ok(path === "/users/me" ? USER : { accessToken: OLD });
    };
    const shown: unknown[] = [];
    void token.restoreSession().then((user) => shown.push(user));
    await vi.advanceTimersByTimeAsync(26_000);
    const { login } = await import("@/app/(auth)/_lib/api");
    void login({ email: "b@b.c", password: "x" }).then(token.startSession);
    await vi.advanceTimersByTimeAsync(HOUR);
    expect(changes).toEqual([other]);
    expect(() => token.requireSameUser(2)).not.toThrow();
  });

  it("처음 되살리는 중에 로그인했으면 늦게 끝난 되살리기가 로그인을 지우지 않는다", async () => {
    reply = async (path) => {
      if (path === "/auth/token/refresh") return ok({ accessToken: OLD });
      await new Promise((resolve) => setTimeout(resolve, 6_000));
      return ok(USER);
    };
    const other = { ...USER, id: 2 };
    const restored = token.restoreSession();
    await vi.advanceTimersByTimeAsync(1_000);
    token.startSession({ accessToken: jwt(2), user: other });
    await vi.advanceTimersByTimeAsync(6_000);
    expect(await restored).toEqual(other);
  });

  it("회원 정보를 기다리는 사이에 로그아웃했으면 되살아나지 않는다", async () => {
    // 다른 탭에서 다른 계정으로 로그인해, 새로 받은 토큰이 그 계정의 것이다.
    reply = async (path) => {
      if (path === "/auth/token/refresh") return ok({ accessToken: jwt(2) });
      if (path === "/auth/logout") return { status: 204 };
      await new Promise((resolve) => setTimeout(resolve, 6_000));
      return ok({ ...USER, id: 2 });
    };
    token.startSession({ accessToken: OLD, user: USER });
    void token.renewAccessToken(OLD).catch(() => {});
    await vi.advanceTimersByTimeAsync(1_000);
    void token.signOut();
    await vi.advanceTimersByTimeAsync(HOUR);
    expect(changes).toEqual([USER, null]);
  });

  it("토큰 요청이 시간을 넘긴 것을 하려던 일이 시간을 넘긴 것으로 알리지 않는다", async () => {
    reply = () => new Promise<never>(() => {});
    token.startSession({ accessToken: OLD, user: USER });
    void token.renewAccessToken(OLD).catch(() => {});
    await vi.advanceTimersByTimeAsync(25_000);
    const late = expect(token.renewAccessToken(OLD)).rejects.toMatchObject({ code: "NOT_SENT" });
    await vi.advanceTimersByTimeAsync(6_000);
    await late;
    expect(refreshCount()).toBe(1);
  });

  it("바뀐 계정을 알아보다 시간을 넘긴 것도 하려던 일이 시간을 넘긴 것으로 알리지 않는다", async () => {
    reply = (path) =>
      path === "/users/me" ? new Promise<never>(() => {}) : ok({ accessToken: jwt(2) });
    token.startSession({ accessToken: OLD, user: USER });
    const late = expect(token.renewAccessToken(OLD)).rejects.toMatchObject({ code: "NOT_SENT" });
    await vi.advanceTimersByTimeAsync(11_000);
    await late;
  });

  it("끝까지 답이 없는 요청은 버리고 새로 보내 되살린다", async () => {
    reply = (path) => {
      if (path !== "/auth/token/refresh") return ok(USER);
      return refreshCount() === 1 ? new Promise<never>(() => {}) : ok({ accessToken: OLD });
    };
    void token.restoreSession();
    await vi.advanceTimersByTimeAsync(HOUR);
    expect(changes).toEqual([USER]);
  });

  it("토큰을 기다리다 그만둔 로그아웃은 보내지 않고 실패로 알린다", async () => {
    reply = () => new Promise<never>(() => {});
    token.startSession({ accessToken: OLD, user: USER });
    void token.renewAccessToken(OLD).catch(() => {});
    const out = expect(token.signOut()).rejects.toMatchObject({ code: "NOT_SENT" });
    await vi.advanceTimersByTimeAsync(11_000);
    await out;
    expect(calls.map(({ path }) => path)).toEqual(["/auth/token/refresh"]);
  });

  it("그사이 로그인하면 더 하지 않는다", async () => {
    reply = () => fail(503, "SERVICE_UNAVAILABLE");
    await token.restoreSession();
    token.startSession({ accessToken: OLD, user: USER });
    await vi.advanceTimersByTimeAsync(HOUR);
    expect(refreshCount()).toBe(1);
  });
});

describe("Refresh 쿠키를 바꾸는 요청", () => {
  it("앞 요청이 끝난 뒤에 하나씩 보낸다", async () => {
    let finish = () => {};
    const order: string[] = [];
    const first = token.changeCookie(() => {
      order.push("비밀번호");
      return new Promise<void>((resolve) => (finish = resolve));
    });
    const second = token.changeCookie(async () => void order.push("로그아웃"));
    await new Promise((resolve) => setTimeout(resolve, 20));
    expect(order).toEqual(["비밀번호"]);
    finish();
    await Promise.all([first, second]);
    expect(order).toEqual(["비밀번호", "로그아웃"]);
  });

  it("토큰을 새로 받는 중이면 끝난 뒤에 보낸다", async () => {
    let finish: (reply: Reply) => void = () => {};
    reply = (path) =>
      path === "/auth/token/refresh"
        ? new Promise<Reply>((resolve) => (finish = resolve))
        : { status: 204 };
    token.startSession({ accessToken: OLD, user: USER });
    const renewed = token.renewAccessToken(OLD);
    await vi.waitFor(() => expect(refreshCount()).toBe(1));
    const out = token.signOut();
    await new Promise((resolve) => setTimeout(resolve, 20));
    expect(calls.some(({ path }) => path === "/auth/logout")).toBe(false);
    finish(ok({ accessToken: NEW }));
    await Promise.all([renewed, out]);
    expect(calls.at(-1)?.path).toBe("/auth/logout");
  });

  it("로그아웃에 답이 없으면 그만두고 로그인한 채로 둔다", async () => {
    vi.useFakeTimers();
    try {
      reply = () => new Promise<never>(() => {});
      token.startSession({ accessToken: OLD, user: USER });
      const out = expect(token.signOut()).rejects.toMatchObject({ code: "TIMEOUT" });
      await vi.advanceTimersByTimeAsync(11_000);
      await out;
      expect(changes).toEqual([USER]);
    } finally {
      vi.useRealTimers();
    }
  });

  it("끝날 때까지 토큰을 새로 받지 않는다", async () => {
    let finish = () => {};
    const held = new Promise<void>((resolve) => (finish = resolve));
    reply = (path, sent) => {
      if (path === "/auth/token/refresh") return ok({ accessToken: NEW });
      return sent === OLD ? fail(401, "TOKEN_EXPIRED") : ok("목록");
    };
    token.startSession({ accessToken: OLD, user: USER });
    const change = token.changeCookie(() => held);
    const list = apiFetch("/postings");
    await new Promise((resolve) => setTimeout(resolve, 20));
    expect(refreshCount()).toBe(0);
    finish();
    await change;
    expect(await list).toBe("목록");
    expect(refreshCount()).toBe(1);
  });

  it("다른 사람이 로그인했으면 줄 서 있던 일을 막는다", () => {
    token.startSession({ accessToken: OLD, user: USER });
    expect(() => token.requireSameUser(1)).not.toThrow();
    token.startSession({ accessToken: jwt(2), user: { ...USER, id: 2 } });
    expect(() => token.requireSameUser(1)).toThrow();
    token.endSession();
    expect(() => token.requireSameUser(2)).toThrow();
  });
});

describe("만료가 가까울 때", () => {
  const timed = (n: number) => `h.${btoa(JSON.stringify({ sub: "1", iat: 1000, exp: 2800, n }))}.s`;
  beforeEach(() => {
    vi.useFakeTimers({ toFake: ["Date"] });
    token.startSession({ accessToken: timed(1), user: USER });
    changes = [];
  });
  afterEach(() => vi.useRealTimers());

  it("공개 API가 로그인 전의 내용을 주지 않게 보내기 전에 새로 받는다", async () => {
    reply = (path) => ok(path === "/auth/token/refresh" ? { accessToken: timed(2) } : "목록");
    await apiFetch("/postings");
    expect(refreshCount()).toBe(0);
    vi.setSystemTime(Date.now() + 1_750_000);
    await Promise.all([apiFetch("/postings"), apiFetch("/postings/1")]);
    expect(refreshCount()).toBe(1);
    expect(calls.slice(-2).map((call) => call.token)).toEqual([timed(2), timed(2)]);
  });

  it("더 이어 갈 수 없으면 로그아웃하고 로그인 전으로 보낸다", async () => {
    reply = (path) =>
      path === "/auth/token/refresh" ? fail(401, "INVALID_REFRESH_TOKEN") : ok("목록");
    vi.setSystemTime(Date.now() + 1_900_000);
    expect(await apiFetch("/postings")).toBe("목록");
    expect(calls.at(-1)?.token).toBeNull();
    expect(changes).toEqual([null]);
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
