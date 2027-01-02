// @vitest-environment jsdom
import {
  focusManager,
  onlineManager,
  QueryClient,
  QueryClientProvider,
} from "@tanstack/react-query";
import { act, cleanup, fireEvent, render, screen, waitFor } from "@testing-library/react";
import { useEffect } from "react";
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";

import { LoginPromptProvider } from "@/components/login-prompt";
import { ToastProvider } from "@/components/toast";
import { SessionProvider, useSession } from "@/lib/auth/session";
import { endSession, onSessionChange, startSession } from "@/lib/auth/token";

import { posting } from "../../jobs/_lib/fixture";
import { renderPage } from "../../jobs/_lib/test-page";
import { options } from "../_lib/fixture";
import { AnalyzeButton } from "./analyze-button";

const router = { push: vi.fn() };
vi.mock("next/navigation", () => ({ useRouter: () => router }));

const USER = { id: 1, email: "a@b.c", nickname: "지원", careerProfileFilled: false };

const ok = (data: unknown) => Response.json({ success: true, data });
const fail = (status: number, code: string, message: string, details = {}) =>
  Response.json({ error: { code, message, details } }, { status });

let calls: string[];
let bodies: unknown[];
let answers: Record<string, () => Response | Promise<Response>>;

/** 그 회원으로 로그인한다. 토큰에는 회원 번호만 담는다. */
const logIn = (user: typeof USER) =>
  startSession({ accessToken: `x.${btoa(JSON.stringify({ sub: String(user.id) }))}.x`, user });

/** 앱의 `SessionKeeper` 처럼 로그인한 회원이 바뀐 것을 화면에 알린다. */
function SessionBridge() {
  const { setUser } = useSession();
  useEffect(() => onSessionChange(setUser), [setUser]);
  return null;
}

/** 나중에 원하는 때에 답하는 요청 */
function later() {
  let answer!: (response: Response) => void;
  const response = new Promise<Response>((resolve) => (answer = resolve));
  return { response: () => response, answer };
}

beforeEach(() => {
  HTMLDialogElement.prototype.showModal = function () {
    this.open = true;
  };
  HTMLDialogElement.prototype.close = function () {
    this.open = false;
  };
  calls = [];
  bodies = [];
  answers = {
    "GET /analyses/options": () => ok(options()),
    "GET /analyses/current": () => ok(null),
    "GET /postings/7": () => ok(posting()),
    // 이 공고의 가장 최근 분석. 이어 볼 때 그 뒤에 생긴 결과인지 가린다.
    "GET /analyses": () => ok({ items: [{ id: 20 }], nextCursor: null, hasNext: false }),
  };
  vi.stubGlobal("fetch", async (input: string, init?: RequestInit) => {
    const url = new URL(input);
    const key = `${init?.method ?? "GET"} ${url.pathname.replace("/api/v1", "")}`;
    calls.push(key);
    if (typeof init?.body === "string") bodies.push(JSON.parse(init.body));
    // 실제 fetch 처럼 그만두라고 하면 답을 기다리지 않는다.
    const stopped = new Promise<never>((_, reject) => {
      init?.signal?.addEventListener("abort", () => reject(new DOMException("", "AbortError")));
    });
    return Promise.race([answers[key](), stopped]);
  });
  logIn(USER);
});

afterEach(() => {
  cleanup();
  vi.unstubAllGlobals();
  router.push.mockReset();
  vi.useRealTimers();
  endSession();
  onlineManager.setOnline(true);
});

function show(user: typeof USER | null = USER) {
  if (!user) endSession();
  renderPage(
    <ToastProvider>
      <LoginPromptProvider>
        <SessionBridge />
        <AnalyzeButton postingId={7} />
      </LoginPromptProvider>
    </ToastProvider>,
    user,
  );
}

const openButton = () => screen.getByRole("button", { name: /맞춤 서류 분석하기/ });

async function openDialog() {
  show();
  fireEvent.click(openButton());
  await screen.findByLabelText("이력서");
}

const select = (name: string) => screen.getByLabelText<HTMLSelectElement>(name);
const submit = () => screen.getByRole<HTMLButtonElement>("button", { name: "분석하기" });

describe("분석 창 열기", () => {
  it("로그인 전에는 자물쇠가 붙고, 누르면 로그인 안내만 띄운다", () => {
    show(null);
    expect(openButton().querySelector("svg")).toBeTruthy();

    fireEvent.click(openButton());

    expect(screen.getByText("로그인이 필요한 기능이에요")).toBeTruthy();
    expect(calls).toEqual([]);
  });

  it("공고, 남은 횟수, 종류마다 처음 값을 보여 준다", async () => {
    await openDialog();

    expect(screen.getByText("오늘 남은 횟수 3 / 5")).toBeTruthy();
    expect(await screen.findByText("채움소프트 · 백엔드 개발자")).toBeTruthy();
    expect(select("이력서").value).toBe("DOCUMENT_VERSION:11");
    expect(select("포트폴리오").value).toBe("APPLICATION_VERSION:21");
    expect(select("자기소개서").value).toBe("");
    expect(submit().disabled).toBe(false);
    expect(
      screen.getByText(
        "직접 고른 내용은 그 문서를 대표(베이스)로 정했을 때만 추천 점수에 들어가요.",
      ),
    ).toBeTruthy();
  });

  it("하나도 고르지 않으면 분석할 수 없다", async () => {
    await openDialog();

    fireEvent.change(select("이력서"), { target: { value: "" } });
    fireEvent.change(select("포트폴리오"), { target: { value: "" } });

    expect(submit().disabled).toBe(true);
  });

  it("못 읽은 문서는 고를 수 없고 이유를 적는다", async () => {
    await openDialog();

    const unreadable = screen.getByRole<HTMLOptionElement>("option", { name: "스캔 이력서 v1" });
    expect(unreadable.disabled).toBe(true);
    expect(screen.getByText("스캔 이력서 v1 · 글자를 읽지 못한 파일이에요")).toBeTruthy();
    // 확인 화면이 생길 때까지 '직접 고르기'는 보이기만 한다.
    const manual = screen.getByRole<HTMLButtonElement>("button", { name: "직접 고르기" });
    expect(manual.disabled).toBe(true);
  });

  // 저장된 결과는 횟수를 쓰지 않아, 새로 분석해야 하는지는 서버가 가린다.
  it("오늘 횟수를 다 써도 누를 수 있고 언제 다시 차는지 알린다", async () => {
    answers["GET /analyses/options"] = () => ok(options({ usage: { limit: 5, remaining: 0 } }));
    answers["POST /analyses"] = () =>
      fail(429, "DAILY_LIMIT_EXCEEDED", "오늘 쓸 수 있는 횟수를 다 썼어요.");
    await openDialog();

    expect(screen.getByText("오늘 횟수를 다 썼어요. 자정에 다시 채워져요.")).toBeTruthy();
    fireEvent.click(submit());

    expect(await screen.findByText("오늘 쓸 수 있는 횟수를 다 썼어요.")).toBeTruthy();
  });

  it("요건 정리가 안 된 공고는 열자마자 알리고 원문을 잇는다", async () => {
    const message = "이 공고는 아직 요건이 정리되지 않아 분석할 수 없어요.";
    answers["GET /analyses/options"] = () => fail(409, "REQUIREMENTS_NOT_READY", message);
    show();
    fireEvent.click(openButton());

    expect(await screen.findByText(message)).toBeTruthy();
    const link = await screen.findByRole("link", { name: "원문 보기" });
    expect(link.getAttribute("href")).toBe("https://example.com/jobs/7");
    expect(screen.queryByRole("button", { name: "분석하기" })).toBeNull();
    expect(calls.filter((call) => call === "GET /analyses/options")).toHaveLength(1);
  });

  it("처음 값을 못 읽으면 다시 시도할 수 있다", async () => {
    answers["GET /analyses/options"] = () => fail(404, "NOT_FOUND", "찾는 대상이 없어요.");
    show();
    fireEvent.click(openButton());

    expect(await screen.findByText("찾는 대상이 없어요.")).toBeTruthy();
    expect(screen.getByRole("button", { name: "다시 시도" })).toBeTruthy();
  });
});

const STARTED_AT = "2026-12-26T10:00:00+09:00";
const started = () =>
  Response.json(
    { success: true, data: { postingId: 7, startedAt: STARTED_AT, reused: false } },
    { status: 202 },
  );
const current = (over: Record<string, unknown> = {}) => ({
  postingId: 7,
  status: "PENDING",
  analysisId: null,
  finishedAt: null,
  progressPercent: 30,
  ...over,
});
const finished = (status: string, over: Record<string, unknown> = {}) =>
  current({
    status,
    analysisId: status === "FAILED" ? null : 31,
    finishedAt: "2026-12-26T10:00:30+09:00",
    progressPercent: status === "FAILED" ? null : 100,
    ...over,
  });

const now = (data: unknown) => {
  answers["GET /analyses/current"] = () => ok(data);
};

const posts = () => calls.filter((call) => call.startsWith("POST"));
const percent = () => screen.getByRole("progressbar").getAttribute("aria-valuenow");
/** 다음에 상태를 묻는 때까지 시간을 보낸다. */
const nextPoll = () => act(() => vi.advanceTimersByTimeAsync(2000));
const press = (name: string) => fireEvent.click(screen.getByRole("button", { name }));

async function start() {
  vi.useFakeTimers({ shouldAdvanceTime: true });
  await openDialog();
  press("분석하기");
}

async function startAndWait() {
  answers["POST /analyses"] = started;
  await start();
  await screen.findByRole("progressbar");
}

describe("분석 시작", () => {
  it("고른 문서의 source 와 versionId, 보내지 않기를 그대로 보낸다", async () => {
    answers["POST /analyses"] = started;
    await openDialog();
    fireEvent.change(select("이력서"), { target: { value: "" } });
    press("분석하기");

    await screen.findByRole("progressbar");
    expect(bodies).toEqual([
      {
        postingId: 7,
        documents: {
          RESUME: null,
          PORTFOLIO: { source: "APPLICATION_VERSION", versionId: 21 },
          COVER_LETTER: null,
        },
      },
    ]);
  });

  it("저장된 결과면 바로 결과 화면으로 간다", async () => {
    answers["POST /analyses"] = () => ok({ id: 31, reused: true });
    await openDialog();
    press("분석하기");

    await vi.waitFor(() => expect(router.push).toHaveBeenCalledWith("/analyses/31"));
    expect(screen.queryByRole("button", { name: "분석하기" })).toBeNull();
  });

  it("상한에 걸리면 서버의 안내를 보여 주고 횟수를 다시 읽는다", async () => {
    answers["POST /analyses"] = () =>
      fail(429, "DAILY_LIMIT_EXCEEDED", "오늘 쓸 수 있는 횟수를 다 썼어요.");
    await openDialog();
    press("분석하기");

    expect(await screen.findByText("오늘 쓸 수 있는 횟수를 다 썼어요.")).toBeTruthy();
    await vi.waitFor(() =>
      expect(calls.filter((call) => call === "GET /analyses/options")).toHaveLength(2),
    );
  });

  it("하루 전체 상한은 서버의 안내를 그대로 보여 준다", async () => {
    const message = "오늘 AI를 부를 수 있는 횟수를 다 썼어요.";
    answers["POST /analyses"] = () => fail(429, "DAILY_AI_CALL_LIMIT_EXCEEDED", message);
    await openDialog();
    press("분석하기");

    expect(await screen.findByText(message)).toBeTruthy();
    expect(submit()).toBeTruthy();
  });

  it("그사이 요건 정리 중이 됐으면 그 안내로 바꾼다", async () => {
    const message = "이 공고는 아직 요건이 정리되지 않아 분석할 수 없어요.";
    answers["POST /analyses"] = () => fail(409, "REQUIREMENTS_NOT_READY", message);
    await openDialog();
    press("분석하기");

    expect(await screen.findByText(message)).toBeTruthy();
    expect(screen.queryByRole("button", { name: "분석하기" })).toBeNull();
  });

  it("같은 공고를 이미 분석 중이면 이어서 기다린다", async () => {
    answers["POST /analyses"] = () =>
      fail(409, "ANALYSIS_IN_PROGRESS", "이미 분석하고 있어요.", {
        postingId: 7,
        startedAt: STARTED_AT,
      });
    await start();
    await screen.findByRole("progressbar");

    now(finished("DONE"));
    await nextPoll();

    await vi.waitFor(() => expect(router.push).toHaveBeenCalledWith("/analyses/31"));
  });

  it("다른 공고를 분석 중이면 그 공고를 잇는다", async () => {
    answers["POST /analyses"] = () => {
      now(current({ postingId: 8 }));
      return fail(409, "ANALYSIS_IN_PROGRESS", "이미 분석하고 있어요.", {
        postingId: 8,
        startedAt: STARTED_AT,
      });
    };
    await openDialog();
    press("분석하기");

    expect(await screen.findByText("다른 공고를 분석하고 있어요.")).toBeTruthy();
    expect(screen.getByRole("link", { name: "그 공고 보기" }).getAttribute("href")).toBe("/jobs/8");
  });
});

describe("외부 AI 처리 동의", () => {
  const TITLE = "문서가 외부 AI 서비스에서 처리돼요";

  beforeEach(() => {
    answers["GET /analyses/options"] = () => ok(options({ aiConsentRequired: true }));
    answers["POST /users/me/ai-consent"] = () => new Response(null, { status: 204 });
    answers["POST /analyses"] = started;
  });

  it("동의를 먼저 묻고, 취소하면 아무것도 보내지 않고 고른 것을 남긴다", async () => {
    await openDialog();
    fireEvent.change(select("이력서"), { target: { value: "" } });
    press("분석하기");
    expect(screen.getByRole("heading", { name: TITLE })).toBeTruthy();
    expect(screen.getByText("고른 문서의 내용을 AI 서비스에 보내 분석해요.")).toBeTruthy();

    press("취소");

    expect(select("이력서").value).toBe("");
    expect(posts()).toEqual([]);
  });

  it("동의하면 동의를 남긴 뒤 분석한다", async () => {
    await openDialog();
    press("분석하기");
    press("동의하고 분석하기");

    await screen.findByRole("progressbar");
    expect(posts()).toEqual(["POST /users/me/ai-consent", "POST /analyses"]);
  });

  it("동의를 남기지 못하면 분석하지 않는다", async () => {
    answers["POST /users/me/ai-consent"] = () =>
      fail(500, "INTERNAL_ERROR", "잠시 뒤에 해 주세요.");
    await openDialog();
    press("분석하기");
    press("동의하고 분석하기");

    expect(await screen.findByText("잠시 뒤에 해 주세요.")).toBeTruthy();
    expect(posts()).toEqual(["POST /users/me/ai-consent"]);
  });

  /** 동의를 남긴 뒤에 읽는 처음 값은 동의가 필요 없다. */
  const agree = () => {
    answers["POST /users/me/ai-consent"] = () => {
      answers["GET /analyses/options"] = () => ok(options());
      return new Response(null, { status: 204 });
    };
  };

  it("동의한 뒤 실패해 다시 하면 동의를 또 묻지 않는다", async () => {
    agree();
    vi.useFakeTimers({ shouldAdvanceTime: true });
    await openDialog();
    press("분석하기");
    press("동의하고 분석하기");
    await screen.findByRole("progressbar");

    now(finished("FAILED"));
    await nextPoll();
    fireEvent.click(await screen.findByRole("button", { name: "다시 하기" }));

    expect(submit()).toBeTruthy();
    expect(screen.queryByRole("heading", { name: TITLE })).toBeNull();
  });

  it("동의했는데 분석 요청이 거절되면 고르기 화면에서 알린다", async () => {
    agree();
    const message = "오늘 쓸 수 있는 횟수를 다 썼어요.";
    answers["POST /analyses"] = () => fail(429, "DAILY_LIMIT_EXCEEDED", message);
    await openDialog();
    press("분석하기");
    press("동의하고 분석하기");

    expect(await screen.findByText(message)).toBeTruthy();
    expect(screen.getByRole("heading", { name: "맞춤 서류 분석" })).toBeTruthy();
    expect(submit()).toBeTruthy();
  });

  it("서버가 동의가 없다고 하면 동의를 묻는다", async () => {
    answers["GET /analyses/options"] = () => ok(options());
    answers["POST /analyses"] = () =>
      fail(409, "AI_CONSENT_REQUIRED", "외부 AI 처리에 먼저 동의해 주세요.");
    await openDialog();
    press("분석하기");

    expect(await screen.findByRole("heading", { name: TITLE })).toBeTruthy();
  });
});

describe("분석 기다리기", () => {
  it("2초마다 물어 퍼센트를 보여 주고, 끝나면 결과 화면으로 간다", async () => {
    await startAndWait();
    expect(percent()).toBe("0");

    now(current({ progressPercent: 45 }));
    const asked = () => calls.filter((call) => call === "GET /analyses/current").length;
    const before = asked();
    await nextPoll();
    expect(asked()).toBe(before + 1);
    // 요청은 2초에 나가지만, 답은 시간을 다 보낸 뒤에 화면에 반영될 수 있다.
    await vi.waitFor(() => expect(percent()).toBe("45"));

    now(finished("DONE"));
    await nextPoll();
    await vi.waitFor(() => expect(router.push).toHaveBeenCalledWith("/analyses/31"));
  });

  it("분석 불가도 결과 화면으로 간다", async () => {
    await startAndWait();
    now(finished("UNAVAILABLE"));
    await nextPoll();

    await vi.waitFor(() => expect(router.push).toHaveBeenCalledWith("/analyses/31"));
  });

  it.each([
    ["DONE", { finishedAt: "2026-12-25T10:00:00+09:00" }],
    ["FAILED", { finishedAt: "2026-12-25T10:00:00+09:00" }],
  ])("남아 있던 지난 %s 상태로는 끝났다고 보지 않는다", async (status, over) => {
    now(finished(status, over));
    await startAndWait();

    expect(percent()).toBe("0");
    expect(router.push).not.toHaveBeenCalled();
  });

  it.each([
    ["실패하면", finished("FAILED")],
    ["시작 전의 결과가 오면", finished("DONE", { finishedAt: "2026-12-26T09:00:00+09:00" })],
    [
      "시작 전에 끝난 다른 공고의 결과가 오면",
      finished("DONE", { postingId: 8, finishedAt: "2026-12-26T09:00:00+09:00" }),
    ],
  ])("%s 실패를 알리고 다시 할 수 있다", async (_, data) => {
    await startAndWait();
    now(data);
    await nextPoll();

    expect(await screen.findByText("분석하지 못했어요. 횟수는 쓰지 않았어요.")).toBeTruthy();
    expect(router.push).not.toHaveBeenCalled();
    press("다시 하기");
    expect(submit()).toBeTruthy();
  });

  it("상태를 한 번 못 읽어도 계속 묻는다", async () => {
    await startAndWait();
    // 한 번만 실패하고 다음부터는 답한다.
    answers["GET /analyses/current"] = () => {
      now(finished("DONE"));
      return fail(500, "INTERNAL_ERROR", "잠시 뒤에 해 주세요.");
    };
    await nextPoll();
    await vi.waitFor(() => expect(router.push).toHaveBeenCalledWith("/analyses/31"));
  });

  it("닫으면 묻지 않고 저절로 옮겨 가지 않는다", async () => {
    await startAndWait();
    press("닫기");
    const asked = calls.length;

    now(finished("DONE"));
    await nextPoll();

    expect(calls).toHaveLength(asked);
    expect(router.push).not.toHaveBeenCalled();
  });

  it("다시 열면 이어서 보이고, 요건을 다시 정리하는 중이어도 그렇다", async () => {
    vi.useFakeTimers({ shouldAdvanceTime: true });
    now(current({ progressPercent: 60 }));
    answers["GET /analyses/options"] = () => fail(409, "REQUIREMENTS_NOT_READY", "정리 중");
    show();
    press("맞춤 서류 분석하기");

    await screen.findByRole("progressbar");
    expect(percent()).toBe("60");
    now(finished("DONE"));
    await nextPoll();
    await vi.waitFor(() => expect(router.push).toHaveBeenCalledWith("/analyses/31"));
  });

  it("열 때 다른 공고를 분석 중이면 시작할 수 없다", async () => {
    now(current({ postingId: 8 }));
    show();
    press("맞춤 서류 분석하기");

    expect(await screen.findByText("다른 공고를 분석하고 있어요.")).toBeTruthy();
    expect(screen.queryByRole("button", { name: "분석하기" })).toBeNull();
  });

  it("지난 상태를 못 읽어도 문서는 고를 수 있다", async () => {
    answers["GET /analyses/current"] = () => fail(500, "INTERNAL_ERROR", "잠시 뒤에 해 주세요.");
    await openDialog();

    expect(submit().disabled).toBe(false);
  });
});

describe("다시 읽기", () => {
  const stale = (client: QueryClient) =>
    ["analyses", "ai-usage"].map((key) => client.getQueryState([key])?.isInvalidated);

  it("창을 열 때와 분석이 끝날 때 지난 분석과 남은 횟수를 새로 읽게 한다", async () => {
    vi.useFakeTimers({ shouldAdvanceTime: true });
    answers["POST /analyses"] = started;
    const client = new QueryClient();
    const fill = () => ["analyses", "ai-usage"].forEach((key) => client.setQueryData([key], {}));
    fill();
    render(
      <QueryClientProvider client={client}>
        <SessionProvider initialUser={USER}>
          <ToastProvider>
            <LoginPromptProvider>
              <AnalyzeButton postingId={7} />
            </LoginPromptProvider>
          </ToastProvider>
        </SessionProvider>
      </QueryClientProvider>,
    );
    press("맞춤 서류 분석하기");
    await screen.findByLabelText("이력서");
    expect(stale(client)).toEqual([true, true]);

    fill();
    press("분석하기");
    await screen.findByRole("progressbar");
    now(finished("DONE"));
    await nextPoll();

    await vi.waitFor(() => expect(stale(client)).toEqual([true, true]));
  });
});

const other = { ...USER, id: 2, email: "b@b.c" };
const escape = () =>
  fireEvent(screen.getByRole("dialog"), new Event("cancel", { cancelable: true }));

describe("회원이 바뀌거나 창을 닫은 뒤", () => {
  let consent: ReturnType<typeof later>;

  beforeEach(() => {
    consent = later();
    answers["GET /analyses/options"] = () => ok(options({ aiConsentRequired: true }));
    answers["POST /users/me/ai-consent"] = consent.response;
    answers["POST /analyses"] = started;
  });

  async function agreeing() {
    await openDialog();
    press("분석하기");
    press("동의하고 분석하기");
    await vi.waitFor(() => expect(posts()).toEqual(["POST /users/me/ai-consent"]));
  }

  const answerConsent = () =>
    act(async () => {
      consent.answer(new Response(null, { status: 204 }));
      await new Promise((resolve) => setTimeout(resolve, 20));
    });

  it("동의 창을 연 채 회원이 바뀌면 창을 버린다", async () => {
    await openDialog();
    press("분석하기");

    act(() => logIn(other));

    expect(screen.queryByRole("dialog")).toBeNull();
    expect(posts()).toEqual([]);
  });

  it("동의를 기다리는 사이에 회원이 바뀌면 분석을 보내지 않는다", async () => {
    await agreeing();
    act(() => logIn(other));
    await answerConsent();

    expect(posts()).toEqual(["POST /users/me/ai-consent"]);
    expect(screen.queryByRole("dialog")).toBeNull();
  });

  it("동의를 기다리는 사이에 창을 닫으면 분석을 보내지 않는다", async () => {
    await agreeing();
    escape();
    await answerConsent();

    expect(posts()).toEqual(["POST /users/me/ai-consent"]);
  });

  it.each([
    [409, "AI_FEATURE_PAUSED", "지금은 맞춤 분석과 AI 문서 읽기를 잠시 멈췄어요."],
    [429, "DAILY_LIMIT_EXCEEDED", "오늘 쓸 수 있는 횟수를 다 썼어요."],
  ])("보낸 뒤 창을 닫아도 거절한 답(%s %s)은 알린다", async (status, code, message) => {
    const request = later();
    answers["GET /analyses/options"] = () => ok(options());
    answers["POST /analyses"] = request.response;
    await openDialog();
    press("분석하기");
    await waitFor(() => expect(calls).toContain("POST /analyses"));
    press("닫기");
    expect(screen.queryByRole("button", { name: "닫기" })).toBeNull();

    await act(async () => request.answer(fail(status, code, message)));

    expect((await screen.findAllByText(message)).length).toBeGreaterThan(0);
    expect(router.push).not.toHaveBeenCalled();
  });

  it("분석을 보낸 뒤에는 취소가 아니라 닫기고, 고른 것을 바꿀 수 없다", async () => {
    answers["POST /analyses"] = later().response;
    await agreeing();
    await answerConsent();

    expect(screen.getByRole("button", { name: "닫기" })).toBeTruthy();
    expect(screen.queryByRole("button", { name: "취소" })).toBeNull();
    expect(screen.getByText("분석을 요청했어요. 창을 닫아도 계속돼요.")).toBeTruthy();
    expect(select("이력서").disabled).toBe(true);
  });

  it("동의 창으로 가면 안내에, 취소하면 분석하기에 초점을 둔다", async () => {
    await openDialog();
    press("분석하기");
    expect(document.activeElement?.textContent).toBe(
      "고른 문서의 내용을 AI 서비스에 보내 분석해요.",
    );

    press("취소");

    expect(document.activeElement).toBe(submit());
  });
});

describe("고른 문서가 사라졌을 때", () => {
  const second = {
    source: "DOCUMENT_VERSION",
    versionId: 13,
    label: "백엔드 이력서 v3",
    readable: true,
  } as const;
  const withSecond = (over = {}) => {
    const base = options(over);
    return {
      ...base,
      choices: { ...base.choices, RESUME: [...base.choices.RESUME, second] },
    };
  };
  const pickSecond = async () => {
    await openDialog();
    fireEvent.change(select("이력서"), { target: { value: "DOCUMENT_VERSION:13" } });
  };

  it("보이는 대로 보내지 않기를 보낸다", async () => {
    answers["GET /analyses/options"] = () => ok(withSecond());
    answers["POST /analyses"] = () => {
      answers["GET /analyses/options"] = () => ok(options());
      answers["POST /analyses"] = started;
      return fail(429, "DAILY_LIMIT_EXCEEDED", "오늘 쓸 수 있는 횟수를 다 썼어요.");
    };
    await pickSecond();
    press("분석하기");
    await vi.waitFor(() => expect(select("이력서").value).toBe(""));

    press("분석하기");

    await screen.findByRole("progressbar");
    expect(bodies.at(-1)).toMatchObject({ documents: { RESUME: null } });
  });

  it("동의를 묻는 사이에 사라지면 다시 고르게 한다", async () => {
    answers["GET /analyses/options"] = () => ok(withSecond({ aiConsentRequired: true }));
    await pickSecond();
    press("분석하기");

    answers["GET /analyses/options"] = () => ok(options({ aiConsentRequired: true }));
    act(() => {
      onlineManager.setOnline(false);
      onlineManager.setOnline(true);
    });

    expect(await screen.findByText("고른 문서가 바뀌었어요. 다시 골라 주세요.")).toBeTruthy();
    expect(select("이력서").value).toBe("");
    expect(posts()).toEqual([]);
  });
});

describe("이어 보던 분석의 끝", () => {
  async function reopen() {
    vi.useFakeTimers({ shouldAdvanceTime: true });
    now(current());
    show();
    press("맞춤 서류 분석하기");
    await screen.findByRole("progressbar");
    await vi.waitFor(() => expect(calls).toContain("GET /analyses"));
  }

  it.each(["DONE", "UNAVAILABLE"])("앞서 있던 %s 결과는 저절로 열지 않는다", async (status) => {
    await reopen();
    now(finished(status, { analysisId: 20 }));
    await nextPoll();

    expect(await screen.findByText("분석 결과를 확인하지 못했어요.")).toBeTruthy();
    expect(screen.getByRole("link", { name: "지난 분석" }).getAttribute("href")).toBe("/analyses");
    expect(router.push).not.toHaveBeenCalled();
  });

  it("앞의 분석 목록이 답하지 않아도 멈춰 있지 않는다", async () => {
    answers["GET /analyses"] = () => new Promise<Response>(() => {});
    await reopen();
    now(finished("DONE"));
    await nextPoll();
    await act(() => vi.advanceTimersByTimeAsync(10_000));

    expect(await screen.findByText("분석 결과를 확인하지 못했어요.")).toBeTruthy();
    expect(router.push).not.toHaveBeenCalled();
  });

  it("앞의 분석 목록을 못 읽었어도 저절로 열지 않는다", async () => {
    answers["GET /analyses"] = () => fail(500, "INTERNAL_ERROR", "잠시 뒤에 해 주세요.");
    await reopen();
    now(finished("DONE"));
    await nextPoll();

    expect(await screen.findByText("분석 결과를 확인하지 못했어요.")).toBeTruthy();
    expect(router.push).not.toHaveBeenCalled();
  });

  it("앞의 분석 목록을 못 읽은 채 다른 공고의 결과가 와도 실패로 알리지 않는다", async () => {
    answers["GET /analyses"] = () => fail(500, "INTERNAL_ERROR", "잠시 뒤에 해 주세요.");
    await reopen();
    now(finished("DONE", { postingId: 8, analysisId: 32 }));
    await nextPoll();

    expect(await screen.findByText("분석 결과를 확인하지 못했어요.")).toBeTruthy();
    expect(screen.queryByText("분석하지 못했어요. 횟수는 쓰지 않았어요.")).toBeNull();
    expect(router.push).not.toHaveBeenCalled();
  });
});

describe("기다리는 사이에 다른 공고의 결과가 더 늦게 온 때", () => {
  const list = (...items: { id: number; createdAt: string }[]) =>
    ok({ items, nextCursor: null, hasNext: false });
  const mine = { id: 31, createdAt: "2026-12-26T10:00:20+09:00" };
  const old = { id: 20, createdAt: "2026-12-25T10:00:00+09:00" };
  const UNKNOWN = "분석 결과를 확인하지 못했어요.";

  async function otherEnded(status: string, answer: () => Response) {
    await startAndWait();
    answers["GET /analyses"] = answer;
    now(finished(status, { postingId: 8, analysisId: status === "FAILED" ? null : 32 }));
    await nextPoll();
  }

  it.each(["DONE", "UNAVAILABLE", "FAILED"])(
    "그 결과가 %s여도 이 공고의 새 결과가 있으면 그리로 간다",
    async (status) => {
      await otherEnded(status, () => list(mine));

      await vi.waitFor(() => expect(router.push).toHaveBeenCalledWith("/analyses/31"));
    },
  );

  it.each([
    ["예전 결과만 있으면", () => list(old)],
    ["결과가 하나도 없으면", () => list()],
    ["목록을 못 읽으면", () => fail(500, "INTERNAL_ERROR", "잠시 뒤에 해 주세요.")],
  ])("%s 확인하지 못했다고 알린다", async (_, answer) => {
    await otherEnded("DONE", answer);

    expect(await screen.findByText(UNKNOWN)).toBeTruthy();
    expect(screen.queryByText("분석하지 못했어요. 횟수는 쓰지 않았어요.")).toBeNull();
    expect(router.push).not.toHaveBeenCalled();
  });

  it.each([
    ["새 결과가 생겼으면 그리로 간다", 21],
    ["앞서 있던 결과뿐이면 열지 않는다", 20],
  ])("이어 보던 분석도 %s", async (_, latest) => {
    vi.useFakeTimers({ shouldAdvanceTime: true });
    now(current());
    show();
    press("맞춤 서류 분석하기");
    await screen.findByRole("progressbar");
    await vi.waitFor(() => expect(calls).toContain("GET /analyses"));

    answers["GET /analyses"] = () => list({ ...old, id: latest });
    now(finished("DONE", { postingId: 8, analysisId: 32 }));
    await nextPoll();

    if (latest === 21) {
      await vi.waitFor(() => expect(router.push).toHaveBeenCalledWith("/analyses/21"));
    } else {
      expect(await screen.findByText(UNKNOWN)).toBeTruthy();
      expect(router.push).not.toHaveBeenCalled();
    }
  });
});

describe("실패로 알리기 전에 이 공고의 새 결과를 확인", () => {
  const list = (...items: { id: number; createdAt: string }[]) =>
    ok({ items, nextCursor: null, hasNext: false });
  const mine = { id: 31, createdAt: "2026-12-26T10:00:20+09:00" };
  const old = { id: 20, createdAt: "2026-12-25T10:00:00+09:00" };
  const down = () => fail(500, "INTERNAL_ERROR", "잠시 뒤에 해 주세요.");
  const FAILED_TEXT = "분석하지 못했어요. 횟수는 쓰지 않았어요.";
  const UNKNOWN = "분석 결과를 확인하지 못했어요.";

  /** 같은 공고를 다시 분석한 것이 실패해, 마지막 상태가 이 공고의 FAILED 다. */
  async function laterFailed(answer: () => Response | Promise<Response>) {
    await startAndWait();
    answers["GET /analyses"] = answer;
    now(finished("FAILED"));
    await nextPoll();
  }

  async function reopen() {
    vi.useFakeTimers({ shouldAdvanceTime: true });
    now(current());
    show();
    press("맞춤 서류 분석하기");
    await screen.findByRole("progressbar");
    await vi.waitFor(() => expect(calls).toContain("GET /analyses"));
  }

  async function expectUnknown() {
    expect(await screen.findByText(UNKNOWN)).toBeTruthy();
    expect(screen.queryByText(FAILED_TEXT)).toBeNull();
    expect(router.push).not.toHaveBeenCalled();
  }

  it("같은 공고가 뒤에 실패했어도 새 결과가 있으면 그리로 간다", async () => {
    await laterFailed(() => list(mine));

    await vi.waitFor(() => expect(router.push).toHaveBeenCalledWith("/analyses/31"));
  });

  it("목록을 못 읽으면 실패라고 하지 않는다", async () => {
    await laterFailed(down);

    await expectUnknown();
  });

  it("목록이 늦으면 실패라고 하지 않는다", async () => {
    await laterFailed(() => new Promise<Response>(() => {}));
    await act(() => vi.advanceTimersByTimeAsync(10_000));

    await expectUnknown();
  });

  it("이어 보던 분석도 새 결과가 있으면 그리로 간다", async () => {
    await reopen();
    answers["GET /analyses"] = () => list({ ...old, id: 21 });
    now(finished("FAILED"));
    await nextPoll();

    await vi.waitFor(() => expect(router.push).toHaveBeenCalledWith("/analyses/21"));
  });

  it("이어 보던 분석에 새 결과가 없으면 실패를 알린다", async () => {
    await reopen();
    now(finished("FAILED"));
    await nextPoll();

    expect(await screen.findByText(FAILED_TEXT)).toBeTruthy();
    expect(router.push).not.toHaveBeenCalled();
  });

  it("앞의 목록을 못 읽었으면 화면에 돌아와도 다시 읽지 않고, 실패라고 하지 않는다", async () => {
    answers["GET /analyses"] = down;
    await reopen();
    await act(() => vi.advanceTimersByTimeAsync(100));
    // 그사이 분석이 끝나, 지금 읽으면 그 결과가 '앞의 결과'가 된다.
    answers["GET /analyses"] = () => list(mine);
    await act(async () => {
      focusManager.setFocused(false);
      focusManager.setFocused(true);
      await vi.advanceTimersByTimeAsync(100);
    });
    focusManager.setFocused(undefined);
    now(finished("FAILED"));
    await nextPoll();

    await expectUnknown();
  });

  it("앞서 확인한 답을 다음에 끝난 상태에 다시 쓰지 않는다", async () => {
    await startAndWait();
    // 실패를 알린 뒤 다시 읽으면 같은 공고를 또 분석하고 있다.
    answers["GET /analyses/current"] = () => {
      now(current());
      return ok(finished("FAILED"));
    };
    await nextPoll();
    await vi.waitFor(() => expect(percent()).toBe("30"));

    answers["GET /analyses"] = () => list(mine);
    now(
      finished("DONE", { postingId: 8, analysisId: 32, finishedAt: "2026-12-26T10:05:00+09:00" }),
    );
    await nextPoll();

    await vi.waitFor(() => expect(router.push).toHaveBeenCalledWith("/analyses/31"));
  });
});

describe("상태를 계속 못 읽을 때", () => {
  const NOTICE = "분석 상태를 확인하지 못하고 있어요.";
  const down = () => fail(500, "INTERNAL_ERROR", "잠시 뒤에 해 주세요.");
  const asked = () => calls.filter((call) => call === "GET /analyses/current").length;
  const wait = (ms: number) => act(() => vi.advanceTimersByTimeAsync(ms));

  it("몇 번 잇달아 실패하면 멈추고, 다시 확인할 수 있다", async () => {
    await startAndWait();
    answers["GET /analyses/current"] = down;
    await nextPoll();
    await wait(1000);

    expect(screen.getByText(NOTICE)).toBeTruthy();
    const count = asked();
    await wait(10_000);
    expect(asked()).toBe(count);

    now(finished("DONE"));
    press("다시 확인");
    await vi.waitFor(() => expect(router.push).toHaveBeenCalledWith("/analyses/31"));
  });

  it("인증에 실패하면 바로 멈춘다", async () => {
    await startAndWait();
    answers["GET /analyses/current"] = () => fail(403, "FORBIDDEN", "권한이 없어요.");
    const before = asked();
    await nextPoll();
    await wait(10_000);

    expect(asked()).toBe(before + 1);
    expect(screen.getByText(NOTICE)).toBeTruthy();
  });

  it("답이 오지 않아도 안내한다", async () => {
    await startAndWait();
    answers["GET /analyses/current"] = later().response;
    await nextPoll();
    await wait(40_000);

    expect(screen.getByText(NOTICE)).toBeTruthy();
  });
});

describe("다시 분석", () => {
  async function openAgain() {
    renderPage(
      <ToastProvider>
        <LoginPromptProvider>
          <AnalyzeButton postingId={7} again />
        </LoginPromptProvider>
      </ToastProvider>,
      USER,
    );
    fireEvent.click(screen.getByRole("button", { name: "다시 분석" }));
    await screen.findByLabelText("이력서");
  }

  beforeEach(() => {
    answers["POST /analyses"] = started;
  });

  it("오늘 횟수를 다 썼으면 막는다", async () => {
    answers["GET /analyses/options"] = () => ok(options({ usage: { limit: 5, remaining: 0 } }));
    await openAgain();

    expect(submit().disabled).toBe(true);
  });

  it("처음 값에서 다시 고르게 하고, 새로 분석한다고 알린다", async () => {
    await openAgain();

    expect(select("이력서").value).toBe("DOCUMENT_VERSION:11");
    expect(
      screen.getByText(
        "하나 이상 골라 주세요. 저장된 결과가 있어도 새로 분석하고 횟수 1번을 써요.",
      ),
    ).toBeTruthy();
    expect(screen.queryByText(/저장된 결과를\s*보여 주고/)).toBeNull();
    expect(posts()).toEqual([]);
  });

  it("연달아 눌러도 한 번만 요청한다", async () => {
    const first = later();
    answers["POST /analyses"] = first.response;
    await openAgain();

    const button = submit();
    // 화면이 다시 그려지기 전의 두 번째 누름과, 답을 기다리는 동안의 누름
    act(() => {
      button.click();
      button.click();
    });
    await act(() => new Promise((resolve) => setTimeout(resolve, 10)));
    fireEvent.click(button);

    expect(posts()).toEqual(["POST /analyses"]);
  });

  it("고른 문서로 forceNew 를 붙여 요청한다", async () => {
    await openAgain();
    fireEvent.change(select("포트폴리오"), { target: { value: "" } });

    press("분석하기");

    await screen.findByRole("progressbar");
    expect(bodies).toEqual([
      {
        postingId: 7,
        forceNew: true,
        documents: {
          RESUME: { source: "DOCUMENT_VERSION", versionId: 11 },
          PORTFOLIO: null,
          COVER_LETTER: null,
        },
      },
    ]);
  });
});
