// @vitest-environment jsdom
import { QueryClient, QueryClientProvider } from "@tanstack/react-query";
import { act, cleanup, fireEvent, render, screen, waitFor, within } from "@testing-library/react";
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";

import { OnboardingProvider } from "@/app/_onboarding/onboarding";
import { LoginPromptProvider } from "@/components/login-prompt";
import { SiteHeader } from "@/components/site-header";
import { ThemeKeeper } from "@/components/theme-keeper";
import { ToastProvider } from "@/components/toast";
import { SessionProvider } from "@/lib/auth/session";
import { SessionKeeper } from "@/lib/auth/session-keeper";
import { endSession, startSession } from "@/lib/auth/token";
import { applyTheme, toggleTheme } from "@/lib/theme";

const router = vi.hoisted(() => ({ push: vi.fn(), replace: vi.fn() }));
vi.mock("next/navigation", () => ({ useRouter: () => router, usePathname: () => "/" }));

const USER = { id: 1, email: "a@b.c", nickname: "지원", careerProfileFilled: false };
const SETTINGS = "/users/me/notification-settings";

type Reply = { status: number; code?: string };
let account: Record<string, unknown>;
let settings: Record<string, unknown>;
let calls: { method: string; path: string; body: Record<string, unknown> }[];
/** 이 요청은 실패시킨다. */
let failures: Record<string, Reply>;
/** 이 요청은 부를 때까지 응답을 미룬다. */
let holds: Record<string, Promise<void>>;
const sent = (method: string, path: string) =>
  calls.filter((call) => call.method === method && call.path === path);

beforeEach(() => {
  HTMLDialogElement.prototype.showModal = function () {
    this.open = true;
  };
  HTMLDialogElement.prototype.close = function () {
    this.open = false;
  };
  calls = [];
  failures = {};
  holds = {};
  account = {
    ...USER,
    emailVerified: true,
    phoneNumber: null,
    phoneVerified: false,
    socialProvider: null,
    hasPassword: true,
    theme: "LIGHT",
    aiConsented: false,
  };
  settings = {
    webEnabled: true,
    recommendEnabled: false,
    scheduleAlertDays: [1, 7],
    deadlineAlertDays: [3],
  };
  vi.stubGlobal("fetch", async (url: string, init: RequestInit) => {
    const path = new URL(url).pathname.replace("/api/v1", "");
    const method = init.method ?? "GET";
    const body = init.body ? JSON.parse(String(init.body)) : {};
    calls.push({ method, path, body });
    const key = `${method} ${path}`;
    await Promise.race([
      holds[key],
      new Promise((_, reject) =>
        init.signal?.addEventListener("abort", () => reject(init.signal?.reason)),
      ),
    ]);
    const failure = failures[key];
    if (failure) {
      const { status, code } = failure;
      return new Response(JSON.stringify({ error: { code, message: code } }), { status });
    }
    const json = (data: unknown) => new Response(JSON.stringify({ success: true, data }));
    if (key === "PATCH /users/me") return json((account = { ...account, ...body }));
    if (key === "GET /users/me") return json(account);
    if (key === `PUT ${SETTINGS}`) return json((settings = body));
    if (key === `GET ${SETTINGS}`) return json(settings);
    if (path === "/auth/token/refresh") {
      return new Response(JSON.stringify({ error: { code: "INVALID_REFRESH_TOKEN" } }), {
        status: 401,
      });
    }
    return new Response(null, { status: 204 });
  });
});

afterEach(() => {
  cleanup();
  act(() => endSession());
  vi.clearAllMocks();
  vi.unstubAllGlobals();
  localStorage.clear();
  delete document.documentElement.dataset.theme;
});

function renderApp() {
  render(
    <QueryClientProvider
      client={new QueryClient({ defaultOptions: { queries: { retry: false } } })}
    >
      <SessionProvider restoring>
        <SessionKeeper />
        <ToastProvider>
          <ThemeKeeper />
          <LoginPromptProvider>
            <OnboardingProvider>
              <SiteHeader />
            </OnboardingProvider>
          </LoginPromptProvider>
        </ToastProvider>
      </SessionProvider>
    </QueryClientProvider>,
  );
}
async function signIn(user = USER) {
  await screen.findByRole("link", { name: "로그인" });
  act(() => startSession({ accessToken: "token", user }));
}
async function openMyPage(tab?: string) {
  renderApp();
  await signIn();
  press("마이페이지 열기");
  if (tab) press(tab);
}
const press = (name: string) => fireEvent.click(screen.getByRole("button", { name }));
const type = (label: RegExp, value: string) =>
  fireEvent.change(screen.getByLabelText(label), { target: { value } });
/** 짧은 알림 글이 뜰 때까지 기다린다. 창이 열려 있으면 읽어 주는 자리가 창 안에도 있다. */
const notified = (message: RegExp) =>
  waitFor(() =>
    expect(screen.getAllByRole("status").map((status) => status.textContent)).toContainEqual(
      expect.stringMatching(message),
    ),
  );
const isOn = (name: string) =>
  screen.getByRole("switch", { name }).getAttribute("aria-checked") === "true";
const flip = (name: string) => fireEvent.click(screen.getByRole("switch", { name }));

describe("내 계정", () => {
  it("닉네임을 저장하면 위쪽 메뉴와 창에 함께 보인다", async () => {
    await openMyPage();
    await screen.findByText("이메일 인증됨");
    type(/닉네임/, "새이름");
    press("저장");
    await notified(/저장했어요/);
    expect(sent("PATCH", "/users/me").map(({ body }) => body)).toEqual([{ nickname: "새이름" }]);
    expect(screen.getByRole("button", { name: "마이페이지 열기" }).textContent).toBe("새새이름");
    expect(screen.getByRole("heading", { name: "새이름" })).toBeTruthy();
  });

  it("저장하는 사이에 창을 닫았다 열어도 새 닉네임이 칸에 보인다", async () => {
    await openMyPage();
    await screen.findByText("이메일 인증됨");
    let respond = () => {};
    holds["PATCH /users/me"] = new Promise((resolve) => (respond = resolve));
    type(/닉네임/, "새이름");
    press("저장");
    press("닫기");
    press("마이페이지 열기");
    respond();
    await notified(/저장했어요/);
    await waitFor(() =>
      expect(screen.getByLabelText<HTMLInputElement>(/닉네임/).value).toBe("새이름"),
    );
  });

  it("저장하는 사이에 이어서 친 글자를 지우지 않는다", async () => {
    await openMyPage();
    await screen.findByText("이메일 인증됨");
    let respond = () => {};
    holds["PATCH /users/me"] = new Promise((resolve) => (respond = resolve));
    type(/닉네임/, "새이름");
    press("저장");
    type(/닉네임/, "새이름둘");
    respond();
    await notified(/저장했어요/);
    expect(screen.getByLabelText<HTMLInputElement>(/닉네임/).value).toBe("새이름둘");
  });

  it("비밀번호를 바꾸면 칸을 비우고, 틀리면 그대로 둔다", async () => {
    await openMyPage();
    await screen.findByLabelText("현재 비밀번호");
    const fill = () => {
      type(/현재 비밀번호/, "Old1234!");
      type(/^새 비밀번호(?! 확인)/, "New1234!");
      type(/새 비밀번호 확인/, "New1234!");
      press("변경");
    };
    failures["PATCH /users/me/password"] = { status: 400, code: "WRONG_CURRENT_PASSWORD" };
    fill();
    await notified(/WRONG_CURRENT_PASSWORD/);
    const current = () => screen.getByLabelText<HTMLInputElement>("현재 비밀번호");
    expect(current().value).toBe("Old1234!");

    failures = {};
    fill();
    await notified(/비밀번호를 바꿨어요/);
    expect(current().value).toBe("");
    expect(sent("PATCH", "/users/me/password").at(-1)?.body).toEqual({
      currentPassword: "Old1234!",
      newPassword: "New1234!",
      newPasswordConfirm: "New1234!",
    });
  });

  it("소셜로 가입했으면 비밀번호 변경을 숨긴다", async () => {
    Object.assign(account, { socialProvider: "KAKAO", hasPassword: false });
    await openMyPage();
    expect(await screen.findByText("카카오 계정으로 로그인")).toBeTruthy();
    expect(screen.queryByLabelText("현재 비밀번호")).toBeNull();
  });

  it("한 번 더 확인한 뒤에만 탈퇴하고 공고로 간다", async () => {
    await openMyPage();
    fireEvent.click(await screen.findByRole("button", { name: "탈퇴" }));
    const confirm = screen.getByRole("dialog", { name: "정말 탈퇴할까요?" });
    expect(sent("DELETE", "/users/me")).toHaveLength(0);
    fireEvent.click(within(confirm).getByRole("button", { name: "탈퇴" }));
    await notified(/탈퇴했어요/);
    expect(sent("DELETE", "/users/me")).toHaveLength(1);
    expect(router.push).toHaveBeenCalledWith("/jobs");
    expect(screen.getByRole("link", { name: "로그인" })).toBeTruthy();
    expect(screen.queryByRole("dialog")).toBeNull();
  });
});

describe("알림 설정", () => {
  it("누른 순서대로 전체를 저장하고 다시 열어도 그대로다", async () => {
    await openMyPage("알림 설정");
    await screen.findByRole("switch", { name: "웹 알림" });
    flip("웹 알림");
    const schedule = screen.getByRole("group", { name: "일정 알림 시점" });
    fireEvent.click(within(schedule).getByRole("button", { name: "3일 전" }));
    await waitFor(() => expect(sent("PUT", SETTINGS)).toHaveLength(2));
    expect(settings).toEqual({
      webEnabled: false,
      recommendEnabled: false,
      scheduleAlertDays: [1, 3, 7],
      deadlineAlertDays: [3],
    });

    press("닫기");
    press("마이페이지 열기");
    await waitFor(() => expect(isOn("웹 알림")).toBe(false));
  });

  it("일정·마감 알림을 껐다 켜면 고른 시점이 돌아온다", async () => {
    await openMyPage("알림 설정");
    await screen.findByRole("switch", { name: "일정·마감 알림" });
    flip("일정·마감 알림");
    await waitFor(() => expect(settings.scheduleAlertDays).toEqual([]));
    expect(isOn("일정·마감 알림")).toBe(false);
    flip("일정·마감 알림");
    await waitFor(() => expect(settings.scheduleAlertDays).toEqual([1, 7]));
    expect(settings.deadlineAlertDays).toEqual([3]);
  });

  it("끄고 다른 탭에 다녀와도 고른 시점이 돌아온다", async () => {
    await openMyPage("알림 설정");
    await screen.findByRole("switch", { name: "일정·마감 알림" });
    flip("일정·마감 알림");
    await waitFor(() => expect(settings.scheduleAlertDays).toEqual([]));
    press("화면 설정");
    press("알림 설정");
    flip("일정·마감 알림");
    await waitFor(() => expect(settings.scheduleAlertDays).toEqual([1, 7]));
  });

  it("저장하는 사이에 다른 탭에 다녀와도 고른 값이 남는다", async () => {
    await openMyPage("알림 설정");
    const day = async (name: string) =>
      fireEvent.click(
        within(await screen.findByRole("group", { name: "일정 알림 시점" })).getByRole("button", {
          name,
        }),
      );
    let respond = () => {};
    holds[`PUT ${SETTINGS}`] = new Promise((resolve) => (respond = resolve));
    await day("당일");
    await waitFor(() => expect(sent("PUT", SETTINGS)).toHaveLength(1));
    press("화면 설정");
    press("알림 설정");
    await act(() => new Promise((resolve) => setTimeout(resolve, 30)));
    await day("3일 전");
    respond();
    await waitFor(() => expect(settings.scheduleAlertDays).toEqual([0, 1, 3, 7]));
  });

  it("다른 기기에서 바꾼 칸을 옛 값으로 덮지 않는다", async () => {
    await openMyPage("알림 설정");
    await screen.findByRole("switch", { name: "웹 알림" });
    settings = { ...settings, recommendEnabled: true };
    flip("웹 알림");
    await waitFor(() => expect(settings.webEnabled).toBe(false));
    expect(settings.recommendEnabled).toBe(true);
    await waitFor(() => expect(isOn("추천 공고 알림")).toBe(true));
  });

  it("줄 서 있던 저장을 다음에 로그인한 사람의 계정으로 보내지 않는다", async () => {
    await openMyPage("알림 설정");
    await screen.findByRole("switch", { name: "웹 알림" });
    let respond = () => {};
    holds[`PUT ${SETTINGS}`] = new Promise((resolve) => (respond = resolve));
    holds["PATCH /users/me"] = holds[`PUT ${SETTINGS}`];
    flip("웹 알림");
    flip("추천 공고 알림");
    act(() => toggleTheme());
    act(() => toggleTheme());
    await waitFor(() => expect(sent("PUT", SETTINGS)).toHaveLength(1));
    await waitFor(() => expect(sent("PATCH", "/users/me")).toHaveLength(1));
    act(() => endSession());
    await signIn({ ...USER, id: 2 });
    respond();
    await act(() => new Promise((resolve) => setTimeout(resolve, 50)));
    expect(sent("PUT", SETTINGS)).toHaveLength(1);
    expect(sent("PATCH", "/users/me")).toHaveLength(1);
    expect(screen.getAllByRole("status").every((status) => !status.textContent)).toBe(true);
  });

  it("저장하지 못하면 알리고 서버의 값으로 되돌린다", async () => {
    failures[`PUT ${SETTINGS}`] = { status: 500, code: "INTERNAL_ERROR" };
    await openMyPage("알림 설정");
    await screen.findByRole("switch", { name: "웹 알림" });
    let respond = () => {};
    holds[`PUT ${SETTINGS}`] = new Promise((resolve) => (respond = resolve));
    flip("웹 알림");
    await waitFor(() => expect(isOn("웹 알림")).toBe(false));
    respond();
    await notified(/저장하지 못했어요/);
    await waitFor(() => expect(isOn("웹 알림")).toBe(true));
  });
});

describe("서버가 답하지 않을 때", () => {
  const never = new Promise<void>(() => {});
  beforeEach(() => void vi.useFakeTimers({ shouldAdvanceTime: true }));
  afterEach(() => void vi.useRealTimers());
  /** 기다리기를 그만두는 10초를 조금 넘긴다. 알림 글은 몇 초 뒤 사라지므로 더 넘기지 않는다. */
  const waitLong = () => act(() => vi.advanceTimersByTimeAsync(10_500));

  it.each([
    ["내 계정", "GET /users/me"],
    ["알림 설정", `GET ${SETTINGS}`],
  ])("%s 탭은 끝없이 기다리지 않고 다시 시도할 수 있다", async (tab, key) => {
    holds[key] = never;
    await openMyPage(tab);
    await waitLong();
    expect(screen.getByText(/서버가 답하지 않아요/)).toBeTruthy();
    delete holds[key];
    press("다시 시도");
    await waitFor(() => expect(screen.queryByText("불러오지 못했어요")).toBeNull());
  });

  it("알림 설정은 저장된 것처럼 두지 않는다", async () => {
    await openMyPage("알림 설정");
    await screen.findByRole("switch", { name: "웹 알림" });
    holds[`PUT ${SETTINGS}`] = never;
    flip("웹 알림");
    await waitFor(() => expect(isOn("웹 알림")).toBe(false));
    await waitLong();
    await waitFor(() => expect(isOn("웹 알림")).toBe(true));
  });

  it("닉네임과 비밀번호 버튼을 다시 누를 수 있다", async () => {
    holds["PATCH /users/me"] = never;
    holds["PATCH /users/me/password"] = never;
    await openMyPage();
    await screen.findByText("이메일 인증됨");
    press("저장");
    type(/현재 비밀번호/, "Old1234!");
    type(/^새 비밀번호(?! 확인)/, "New1234!");
    type(/새 비밀번호 확인/, "New1234!");
    press("변경");
    await waitLong();
    expect(screen.getByRole("button", { name: "저장" }).ariaDisabled).toBe("false");
    expect(screen.getByRole("button", { name: "변경" }).ariaDisabled).toBe("false");
    // 서버에서는 바뀌었을 수 있다. 그냥 다시 하라고 하면 "현재 비밀번호가 틀렸다"고 나온다.
    await notified(/비밀번호가 바뀌었을 수 있어요/);
  });

  it("탈퇴 확인 창에 갇히지 않는다", async () => {
    holds["DELETE /users/me"] = never;
    await openMyPage();
    fireEvent.click(await screen.findByRole("button", { name: "탈퇴" }));
    const confirm = screen.getByRole("dialog", { name: "정말 탈퇴할까요?" });
    fireEvent.click(within(confirm).getByRole("button", { name: "탈퇴" }));
    await waitLong();
    await notified(/탈퇴가 처리됐을 수 있어요/);
    fireEvent.click(within(confirm).getByRole("button", { name: "취소" }));
    expect(screen.queryByRole("dialog", { name: "정말 탈퇴할까요?" })).toBeNull();
  });
});

describe("화면 설정", () => {
  const theme = () => document.documentElement.dataset.theme;

  it("위쪽 메뉴의 버튼과 같은 값을 바꾸고 계정에 저장한다", async () => {
    await openMyPage("화면 설정");
    expect(isOn("밝은 화면")).toBe(true);
    flip("밝은 화면");
    expect(theme()).toBe("dark");
    act(() => toggleTheme());
    expect(isOn("밝은 화면")).toBe(true);
    await waitFor(() =>
      expect(sent("PATCH", "/users/me").map(({ body }) => body)).toEqual([
        { theme: "DARK" },
        { theme: "LIGHT" },
      ]),
    );
  });

  it("로그인하면 계정에 저장된 화면을 보여 준다", async () => {
    account.theme = "DARK";
    renderApp();
    await signIn();
    await waitFor(() => expect(theme()).toBe("dark"));
    expect(sent("PATCH", "/users/me")).toHaveLength(0);
  });

  it("로그인하기 전에 직접 골랐으면 그것을 계정에 저장한다", async () => {
    account.theme = "LIGHT";
    renderApp();
    await screen.findByRole("link", { name: "로그인" });
    act(() => toggleTheme());
    await signIn();
    await waitFor(() => expect(account.theme).toBe("DARK"));
    expect(theme()).toBe("dark");
  });

  it("예전에 이 브라우저에서 고른 화면은 계정의 값을 바꾸지 않는다", async () => {
    applyTheme("DARK");
    renderApp();
    await signIn();
    await waitFor(() => expect(theme()).toBe("light"));
    expect(sent("PATCH", "/users/me")).toHaveLength(0);
  });
});

describe("로그아웃", () => {
  it("서버에서도 끝내고 공고로 가며, 다시 로그인해도 창이 저절로 열리지 않는다", async () => {
    await openMyPage();
    press("로그아웃");
    press("로그아웃");
    await waitFor(() => expect(router.push).toHaveBeenCalledWith("/jobs"));
    expect(sent("POST", "/auth/logout")).toHaveLength(1);
    await signIn();
    expect(screen.queryByRole("dialog")).toBeNull();
  });

  it("서버가 답하지 않아도 창을 닫을 수 있다", async () => {
    let respond = () => {};
    holds["POST /auth/logout"] = new Promise((resolve) => (respond = resolve));
    await openMyPage();
    press("로그아웃");
    await waitFor(() =>
      expect(screen.getByRole("button", { name: "로그아웃" }).ariaDisabled).toBe("true"),
    );
    press("닫기");
    expect(screen.queryByRole("dialog")).toBeNull();
    respond();
    await waitFor(() => expect(router.push).toHaveBeenCalledWith("/jobs"));
  });

  it("서버에 닿지 못하면 로그인한 채로 두고 알린다", async () => {
    failures["POST /auth/logout"] = { status: 503, code: "SERVICE_UNAVAILABLE" };
    await openMyPage();
    press("로그아웃");
    await notified(/로그아웃하지 못했어요/);
    expect(screen.getByRole("dialog", { name: "마이페이지" })).toBeTruthy();
    expect(router.push).not.toHaveBeenCalled();
  });
});
