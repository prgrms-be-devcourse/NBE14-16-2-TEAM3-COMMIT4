// @vitest-environment jsdom
import { QueryClient, QueryClientProvider } from "@tanstack/react-query";
import { act, cleanup, fireEvent, render, screen, waitFor, within } from "@testing-library/react";
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";

import { LoginPromptProvider } from "@/components/login-prompt";
import { SiteHeader } from "@/components/site-header";
import { ToastProvider } from "@/components/toast";
import { SessionProvider } from "@/lib/auth/session";
import { SessionKeeper } from "@/lib/auth/session-keeper";
import { endSession, startSession } from "@/lib/auth/token";
import type { Notification } from "@/lib/notifications";

import NotificationsPage from "./page";

const nav = vi.hoisted(() => ({ pathname: "/notifications" }));
vi.mock("next/navigation", () => ({
  useRouter: () => ({ push: vi.fn(), replace: vi.fn() }),
  usePathname: () => nav.pathname,
}));

const USER = { id: 1, email: "a@b.c", nickname: "지원", careerProfileFilled: false };
const LIST = "GET /notifications";
const COUNT = "GET /notifications/unread-count";
const READ_ALL = "POST /notifications/read-all";

const notification = (id: number, more: Partial<Notification> = {}): Notification => ({
  id,
  type: "SCHEDULE",
  title: `알림 ${id}`,
  body: `내용 ${id}`,
  applicationId: 100 + id,
  recommendCount: null,
  read: false,
  createdAt: "2026-12-25T09:00:00+09:00",
  ...more,
});

/** 서버에 있는 내 알림. 최신 순이다. */
let rows: Notification[];
let calls: { key: string; query: string }[];
let settings: Record<string, unknown>;
/** 이 요청은 실패시킨다. */
let failures: Set<string>;
/** 이 요청은 풀어 줄 때까지 답하지 않는다. 처리는 `late`면 받자마자, 아니면 풀어 준 뒤에 한다. */
let holds: Record<string, { until: Promise<void>; late?: boolean }>;
const sent = (key: string) => calls.filter((call) => call.key === key);

function hold(key: string, late = false) {
  let release = () => {};
  holds[key] = { until: new Promise((resolve) => (release = resolve)), late };
  return () => {
    delete holds[key];
    release();
  };
}

function handle(key: string, params: URLSearchParams, body?: string) {
  const json = (data: unknown) => new Response(JSON.stringify({ success: true, data }));
  const unread = () => rows.filter((row) => !row.read).length;
  if (key === LIST) {
    const cursor = Number(params.get("cursor") ?? Infinity);
    const left = rows.filter((row) => row.id < cursor);
    const items = left.slice(0, 20);
    const hasNext = left.length > 20;
    const nextCursor = hasNext ? String(items.at(-1)!.id) : null;
    return json({ items, unreadCount: unread(), nextCursor, hasNext });
  }
  if (key === COUNT) return json({ count: unread() });
  if (key === READ_ALL) rows = rows.map((row) => ({ ...row, read: true }));
  const id = Number(/^PATCH \/notifications\/(\d+)\/read$/.exec(key)?.[1]);
  if (id) rows = rows.map((row) => (row.id === id ? { ...row, read: true } : row));
  if (key.endsWith("/notification-settings")) {
    if (body) settings = JSON.parse(body);
    return json(settings);
  }
  return new Response(null, { status: 204 });
}

beforeEach(() => {
  HTMLDialogElement.prototype.showModal = function () {
    this.open = true;
  };
  HTMLDialogElement.prototype.close = function () {
    this.open = false;
  };
  nav.pathname = "/notifications";
  rows = [notification(3), notification(2), notification(1, { read: true })];
  calls = [];
  settings = {
    webEnabled: true,
    recommendEnabled: false,
    scheduleAlertDays: [1, 7],
    deadlineAlertDays: [1],
  };
  failures = new Set();
  holds = {};
  vi.stubGlobal("fetch", async (url: string, init: RequestInit) => {
    const { pathname, searchParams } = new URL(url);
    const key = `${init.method ?? "GET"} ${pathname.replace("/api/v1", "")}`;
    calls.push({ key, query: searchParams.toString() });
    if (key.endsWith("/auth/token/refresh")) {
      return new Response(JSON.stringify({ error: { code: "INVALID_REFRESH_TOKEN" } }), {
        status: 401,
      });
    }
    const held = holds[key];
    const early = held?.late ? handle(key, searchParams) : null;
    await Promise.race([
      held?.until,
      new Promise((_, reject) =>
        init.signal?.addEventListener("abort", () => reject(init.signal?.reason)),
      ),
    ]);
    if (failures.has(key)) {
      const error = { code: "INTERNAL_SERVER_ERROR", message: "서버 오류예요." };
      return new Response(JSON.stringify({ error }), { status: 500 });
    }
    return early ?? handle(key, searchParams, init.body as string);
  });
});

afterEach(() => {
  cleanup();
  act(() => endSession());
  vi.useRealTimers();
  vi.unstubAllGlobals();
});

async function open() {
  const client = new QueryClient({ defaultOptions: { queries: { staleTime: 60_000 } } });
  const app = () => (
    <QueryClientProvider client={client}>
      <SessionProvider restoring>
        <SessionKeeper />
        <ToastProvider>
          <LoginPromptProvider>
            <SiteHeader />
            <main>
              <NotificationsPage />
            </main>
          </LoginPromptProvider>
        </ToastProvider>
      </SessionProvider>
    </QueryClientProvider>
  );
  const { rerender } = render(app());
  await screen.findByText("로그인이 필요한 기능이에요");
  act(() => startSession({ accessToken: "token", user: USER }));
  return { goTo: (pathname: string) => ((nav.pathname = pathname), rerender(app())) };
}
const bell = () => screen.getByRole("link", { name: /^알림( .+개 안 읽음)?$/ });
const bellSays = (name: string) =>
  waitFor(() => expect(bell().getAttribute("aria-label")).toBe(name));
const row = (id: number) => screen.findByRole("link", { name: new RegExp(`알림 ${id} ?(내용|$)`) });
const unreadDots = () => screen.queryAllByRole("img", { name: "안 읽음" }).length;
const press = (name: string | RegExp) => fireEvent.click(screen.getByRole("button", { name }));
const notified = (message: RegExp) =>
  waitFor(() =>
    expect(screen.getAllByRole("status").map((status) => status.textContent)).toContainEqual(
      expect.stringMatching(message),
    ),
  );

describe("알림 종", () => {
  it.each([
    [0, "알림", ""],
    [2, "알림 2개 안 읽음", "2"],
    [120, "알림 120개 안 읽음", "99+"],
  ])("안 읽은 알림이 %d개면 '%s'로 읽어 준다", async (count, name, badge) => {
    rows = Array.from({ length: count }, (_, i) => notification(count - i));
    await open();
    await waitFor(() => expect(sent(COUNT)).not.toHaveLength(0));
    await bellSays(name);
    expect(bell().textContent).toBe(badge);
  });

  it("개수를 받지 못하면 숫자 없이 두고 알리지 않는다", async () => {
    failures.add(COUNT);
    await open();
    await row(3);
    await waitFor(() => expect(sent(COUNT).length).toBeGreaterThan(0));
    expect(bell().getAttribute("aria-label")).toBe("알림");
    expect(screen.queryByText("서버 오류예요.")).toBeNull();
  });

  it("화면을 옮기거나 1분이 지나면 다시 받는다", async () => {
    vi.useFakeTimers({ shouldAdvanceTime: true });
    const { goTo } = await open();
    await bellSays("알림 2개 안 읽음");
    rows = [notification(4), ...rows];
    goTo("/calendar");
    await bellSays("알림 3개 안 읽음");
    rows = [notification(5), ...rows];
    await act(() => vi.advanceTimersByTimeAsync(60_500));
    await bellSays("알림 4개 안 읽음");
  });

  it("알림 화면에서 다시 누르면 목록도 새로 받는다", async () => {
    await open();
    await row(3);
    rows = [notification(4), ...rows];
    fireEvent.click(bell());
    await row(4);
    await bellSays("알림 3개 안 읽음");
  });
});

describe("알림 목록", () => {
  it("안 읽은 것을 표시하고, 종류에 맞는 화면으로 잇는다", async () => {
    rows = [
      notification(4, { type: "RECOMMEND", applicationId: null, recommendCount: 3, body: null }),
      notification(3, { type: "DEADLINE" }),
      notification(2, { type: "POSTING_CHANGED", read: true }),
    ];
    await open();
    await row(3);
    const links = within(screen.getByRole("main")).getAllByRole("link");
    expect(links.map((link) => link.getAttribute("href"))).toEqual([
      "/jobs?view=RECOMMENDED",
      "/applications/103",
      "/applications/102",
    ]);
    expect(unreadDots()).toBe(2);
  });

  it("누르면 읽음으로 바꾸고 종의 숫자를 줄인다. 읽은 것은 다시 보내지 않는다", async () => {
    await open();
    fireEvent.click(await row(3));
    await bellSays("알림 1개 안 읽음");
    await waitFor(() => expect(unreadDots()).toBe(1));
    fireEvent.click(await row(1));
    fireEvent.click(await row(3));
    expect(calls.filter(({ key }) => key.startsWith("PATCH")).map(({ key }) => key)).toEqual([
      "PATCH /notifications/3/read",
    ]);
  });

  it("읽기 전에 센 개수가 늦게 와도 종의 숫자가 되돌아가지 않는다", async () => {
    const { goTo } = await open();
    await bellSays("알림 2개 안 읽음");
    const release = hold(COUNT, true);
    goTo("/applications");
    await waitFor(() => expect(sent(COUNT)).toHaveLength(2));
    delete holds[COUNT];
    fireEvent.click(await row(3));
    await bellSays("알림 1개 안 읽음");
    release();
    await act(() => new Promise((resolve) => setTimeout(resolve, 30)));
    expect(bell().getAttribute("aria-label")).toBe("알림 1개 안 읽음");
  });

  it("읽음으로 바꾸지 못하면 안 읽은 채로 둔다", async () => {
    failures.add("PATCH /notifications/3/read");
    await open();
    fireEvent.click(await row(3));
    await waitFor(() => expect(sent(LIST).length).toBeGreaterThan(1));
    expect(unreadDots()).toBe(2);
    expect(bell().getAttribute("aria-label")).toBe("알림 2개 안 읽음");
  });

  it("20개씩 이어 보고, 이어 받지 못하면 받은 것은 두고 다시 시도한다", async () => {
    rows = Array.from({ length: 25 }, (_, i) => notification(25 - i));
    await open();
    await row(25);
    failures.add(LIST);
    press("더 보기");
    await screen.findByRole("button", { name: "다시 시도" }, { timeout: 3_000 });
    expect(await row(25)).toBeTruthy();
    failures.clear();
    press("다시 시도");
    await row(1);
    expect(sent(LIST).at(-1)!.query).toBe("cursor=6");
    expect(screen.queryByRole("button", { name: "더 보기" })).toBeNull();
  });

  it("불러오지 못하면 알리고 다시 시도할 수 있다", async () => {
    failures.add(LIST);
    await open();
    await screen.findByText("불러오지 못했어요", {}, { timeout: 3_000 });
    failures.clear();
    press("다시 시도");
    await row(3);
  });

  it("서버가 답하지 않으면 10초 뒤에 알린다", async () => {
    vi.useFakeTimers({ shouldAdvanceTime: true });
    hold(LIST);
    await open();
    await waitFor(() => expect(sent(LIST)).toHaveLength(1));
    await act(() => vi.advanceTimersByTimeAsync(9_000));
    expect(screen.queryByText("불러오지 못했어요")).toBeNull();
    await act(() => vi.advanceTimersByTimeAsync(1_500));
    await screen.findByText("불러오지 못했어요");
  });

  it("설정 창에서 끄고 닫았다가 다른 창에서 다시 켜도 고른 시점이 돌아온다", async () => {
    await open();
    await row(3);
    const flip = async () =>
      fireEvent.click(await screen.findByRole("switch", { name: "일정·마감 알림" }));
    press("알림 설정");
    await flip();
    await waitFor(() => expect(settings.scheduleAlertDays).toEqual([]));
    press("닫기");
    press("마이페이지 열기");
    const dialog = within(document.querySelector<HTMLElement>("dialog[open]")!);
    fireEvent.click(dialog.getByRole("button", { name: "알림 설정" }));
    await flip();
    await waitFor(() => expect(settings.scheduleAlertDays).toEqual([1, 7]));
    expect(settings.deadlineAlertDays).toEqual([1]);
  });

  it("알림이 없으면 알려 주고 알림 설정을 연다", async () => {
    rows = [];
    await open();
    await screen.findByText("새 알림이 없어요");
    fireEvent.click(screen.getAllByRole("button", { name: "알림 설정" })[0]);
    const dialog = within(document.querySelector("dialog[open]")!);
    await dialog.findByRole("switch", { name: "웹 알림" });
    fireEvent.click(dialog.getByRole("button", { name: "내 계정" }));
    fireEvent.click(dialog.getByRole("button", { name: "닫기" }));
    expect(document.querySelector("dialog[open]")).toBeNull();
    // 앞에서 다른 탭을 봤어도 알림 설정부터 연다.
    fireEvent.click(screen.getAllByRole("button", { name: "알림 설정" })[0]);
    await within(document.querySelector("dialog[open]")!).findByRole("switch", {
      name: "웹 알림",
    });
  });
});

describe("더 보기와 새로 받기가 겹칠 때", () => {
  const LAST = "모아 보기 1";
  beforeEach(() => {
    rows = Array.from({ length: 25 }, (_, i) => notification(25 - i));
    rows[24].title = LAST;
  });

  it("모두 읽음의 답을 기다리며 이어 봐도 이어 받은 것이 남는다", async () => {
    await open();
    await row(25);
    const answerRead = hold(READ_ALL);
    press("모두 읽음");
    await waitFor(() => expect(sent(READ_ALL)).toHaveLength(1));
    const answerList = hold(LIST);
    press("더 보기");
    await waitFor(() => expect(sent(LIST).at(-1)!.query).toBe("cursor=6"));
    answerRead();
    await bellSays("알림");
    answerList();
    await screen.findByText(LAST);
    await waitFor(() => expect(unreadDots()).toBe(0));
  });

  it.each([
    ["종을 눌러도", () => fireEvent.click(bell()), 25],
    ["모두 읽음을 눌러도", () => press("모두 읽음"), 0],
  ])("이어 받는 중에 %s 이어 받은 것이 남는다", async (_name, act, unread) => {
    await open();
    await row(25);
    const answerList = hold(LIST);
    press("더 보기");
    await waitFor(() => expect(sent(LIST).at(-1)!.query).toBe("cursor=6"));
    act();
    await waitFor(() => expect(sent(COUNT).length).toBeGreaterThan(1));
    answerList();
    await screen.findByText(LAST);
    await waitFor(() => expect(unreadDots()).toBe(unread));
  });

  it.each([
    ["모두 읽음", () => press("모두 읽음"), 0],
    ["하나 읽음", async () => void fireEvent.click(await row(25)), 24],
  ])(
    "이어 받는 중에 %s으로 바꾼 것이 안 읽음으로 되돌아가지 않는다",
    async (_name, read, unread) => {
      await open();
      await row(25);
      const answerMore = hold(LIST);
      press("더 보기");
      await waitFor(() => expect(sent(LIST).at(-1)!.query).toBe("cursor=6"));
      await read();
      await waitFor(() => expect(sent(COUNT).length).toBeGreaterThan(1));
      answerMore();
      // 이어 받은 뒤 새로 받는 답은 오지 않는다.
      hold(LIST);
      await screen.findByText(LAST);
      expect(unreadDots()).toBe(unread);
    },
  );

  it("새로 받는 중에는 더 보기를 막아 새 알림을 놓치지 않는다", async () => {
    await open();
    await row(25);
    rows = [notification(26), ...rows];
    const answerList = hold(LIST);
    fireEvent.click(bell());
    await waitFor(() => expect(sent(LIST)).toHaveLength(2));
    press("더 보기");
    answerList();
    await row(26);
  });
});

describe("모두 읽음", () => {
  it("모두 읽음으로 바꾸고 종의 숫자를 없앤다", async () => {
    await open();
    await row(3);
    press("모두 읽음");
    await waitFor(() => expect(unreadDots()).toBe(0));
    await bellSays("알림");
  });

  it("처음 받는 목록과 개수가 늦게 와도 읽기 전 모습이 남지 않는다", async () => {
    const releases = [hold(LIST, true), hold(COUNT, true)];
    await open();
    await waitFor(() => expect([sent(LIST).length, sent(COUNT).length]).toEqual([1, 1]));
    delete holds[LIST];
    delete holds[COUNT];
    press("모두 읽음");
    await waitFor(() => expect(sent(READ_ALL)).toHaveLength(1));
    await act(() => new Promise((resolve) => setTimeout(resolve, 30)));
    releases.forEach((release) => release());
    await row(3);
    await act(() => new Promise((resolve) => setTimeout(resolve, 30)));
    expect(unreadDots()).toBe(0);
    expect(bell().getAttribute("aria-label")).toBe("알림");
  });

  it("바꾼 뒤 목록을 새로 받지 못해도 읽은 것으로 보인다", async () => {
    await open();
    await row(3);
    failures.add(LIST);
    press("모두 읽음");
    await waitFor(() => expect(unreadDots()).toBe(0));
  });

  it("바꾸지 못하면 알리고 안 읽은 채로 둔다", async () => {
    failures.add(READ_ALL);
    await open();
    await row(3);
    press("모두 읽음");
    await notified(/서버 오류예요/);
    expect(unreadDots()).toBe(2);
  });

  it("답이 없으면 10초 뒤에 알리고 다시 누를 수 있다", async () => {
    vi.useFakeTimers({ shouldAdvanceTime: true });
    const release = hold(READ_ALL);
    await open();
    await row(3);
    press("모두 읽음");
    press("모두 읽음");
    await act(() => vi.advanceTimersByTimeAsync(10_500));
    await notified(/서버가 답하지 않아요/);
    expect(sent(READ_ALL)).toHaveLength(1);
    release();
    press("모두 읽음");
    await waitFor(() => expect(unreadDots()).toBe(0));
  });

  it("하나 읽음이 끝난 뒤에 보낸다. 겹치면 서버에서 교착이 날 수 있다", async () => {
    await open();
    const target = await row(3);
    const release = hold("PATCH /notifications/3/read");
    fireEvent.click(target);
    press("모두 읽음");
    await act(() => new Promise((resolve) => setTimeout(resolve, 30)));
    expect(sent(READ_ALL)).toHaveLength(0);
    release();
    await waitFor(() => expect(unreadDots()).toBe(0));
    expect(sent(READ_ALL)).toHaveLength(1);
  });

  it("기다리는 사이에 다른 사람이 로그인하면 그 사람의 알림을 읽음으로 바꾸지 않는다", async () => {
    await open();
    const target = await row(3);
    const release = hold("PATCH /notifications/3/read");
    fireEvent.click(target);
    press("모두 읽음");
    await waitFor(() => expect(calls.some(({ key }) => key.startsWith("PATCH"))).toBe(true));
    act(() => startSession({ accessToken: "other", user: { ...USER, id: 2 } }));
    release();
    await act(() => new Promise((resolve) => setTimeout(resolve, 50)));
    expect(sent(READ_ALL)).toHaveLength(0);
  });
});
