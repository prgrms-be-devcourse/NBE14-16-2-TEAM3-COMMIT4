// @vitest-environment jsdom
import { act, cleanup, fireEvent, screen, within } from "@testing-library/react";
import { Activity, useLayoutEffect, useState } from "react";
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";

import { OnboardingProvider } from "@/app/_onboarding/onboarding";
import { LoginPromptProvider } from "@/components/login-prompt";
import { ToastProvider } from "@/components/toast";
import type { SessionUser } from "@/lib/auth/session";
import { endSession, startSession } from "@/lib/auth/token";

import { fail, ok, renderPage } from "../jobs/_lib/test-page";
import type { CalendarEvent } from "./_lib/api";
import CalendarPage from "./page";

vi.mock("next/navigation", () => ({
  useRouter: () => ({ push: () => {}, replace: () => {} }),
  usePathname: () => "/calendar",
  useSearchParams: () => new URLSearchParams(search),
}));

let search = "";

const member: SessionUser = {
  id: 1,
  email: "a@example.com",
  nickname: "회원",
  careerProfileFilled: true,
};

function server(
  answer: (query: URLSearchParams) => Response | Promise<Response> = () => answerOf(),
) {
  const calls: string[] = [];
  vi.stubGlobal("fetch", async (input: string) => {
    const url = new URL(input);
    calls.push(decodeURIComponent(url.pathname.replace("/api/v1", "") + url.search));
    return answer(url.searchParams);
  });
  return calls;
}

const answerOf = (...events: unknown[]) => ok({ events });

const event = (over: Partial<CalendarEvent> = {}): CalendarEvent => ({
  type: "SCHEDULE",
  layer: "MY",
  date: "2026-12-29",
  startTime: null,
  endTime: null,
  title: "일정",
  scheduleKind: "INTERVIEW",
  applicationId: 7,
  postingId: 70,
  applicationStatus: null,
  hasOverlap: false,
  ...over,
});

const deadline = (layer: CalendarEvent["layer"], over: Partial<CalendarEvent> = {}) =>
  event({
    type: "DEADLINE",
    layer,
    date: "2026-12-23",
    scheduleKind: null,
    hasOverlap: null,
    ...over,
  });

const click = (name: string | RegExp) => fireEvent.click(screen.getByRole("button", { name }));

const show = (user: SessionUser | null = member) => {
  if (!user) endSession();
  return renderPage(
    <ToastProvider>
      <LoginPromptProvider>
        <OnboardingProvider>
          <CalendarPage />
        </OnboardingProvider>
      </LoginPromptProvider>
    </ToastProvider>,
    user,
  );
};

/** 받은 답이 화면에 그려질 때까지 */
const settle = () => act(() => new Promise<void>((resolve) => setTimeout(resolve, 20)));

beforeEach(() => {
  // 한국은 12월 29일 새벽이고 UTC 로는 아직 28일이다.
  vi.useFakeTimers({ toFake: ["Date"] });
  vi.setSystemTime(new Date("2026-12-28T16:00:00Z"));
  startSession({ accessToken: "token", user: member });
});

afterEach(() => {
  search = "";
  cleanup();
  vi.useRealTimers();
  vi.unstubAllEnvs();
  vi.unstubAllGlobals();
});

describe("캘린더", () => {
  it("로그인 전에는 안내만 보여 주고 캘린더를 부르지 않는다", async () => {
    const calls = server();

    show(null);
    await settle();

    expect(screen.getByText(/달력 하나에서 볼 수 있어요/)).toBeTruthy();
    expect(calls).toEqual([]);
  });

  it("한국 날짜의 오늘과 이번 달을 먼저 보이고 달을 옮기며, 보이는 칸 전체를 요청한다", async () => {
    vi.stubEnv("TZ", "America/Los_Angeles");
    const calls = server(() => answerOf(event({ date: "2027-01-02", title: "다음 달 일정" })));
    const month = () => screen.getByRole("heading", { level: 2, name: /년/ }).textContent;
    const selected = () => screen.getByRole("button", { pressed: true }).getAttribute("aria-label");

    show();
    await settle();

    expect(month()).toBe("2026년 12월");
    expect(selected()).toBe("12월 29일 (화)");
    expect(screen.getByRole("button", { name: /^12월 29일/ }).getAttribute("aria-current")).toBe(
      "date",
    );
    expect(calls.at(-1)).toContain("from=2026-11-29&to=2027-01-02");
    expect(screen.getByRole("button", { name: "1월 2일 (토), 일정 1개" })).toBeTruthy();

    click("다음 달");
    await settle();
    expect(month()).toBe("2027년 1월");
    expect(selected()).toBe("1월 1일 (금)");
    expect(calls.at(-1)).toContain("from=2026-12-27&to=2027-02-06");

    click("이전 달");
    click("이전 달");
    await settle();
    expect(month()).toBe("2026년 11월");

    click("오늘");
    expect(month()).toBe("2026년 12월");
    expect(selected()).toBe("12월 29일 (화)");

    click(/^1월 2일/);
    expect(month()).toBe("2027년 1월");
    expect(selected()).toMatch(/^1월 2일/);
  });

  it("켜진 층만 다시 요청하고, 모두 끄면 요청 없이 빈 달력을 보여 준다", async () => {
    const calls = server(() => answerOf(event()));
    const toggle = (name: string) => fireEvent.click(screen.getByRole("switch", { name }));
    const checked = (name: string) =>
      screen.getByRole("switch", { name }).getAttribute("aria-checked");
    const layers = () => new URLSearchParams(calls.at(-1)?.split("?")[1]).get("layers");

    show();
    await settle();

    expect(["내 일정", "추천 공고", "전체 공고"].map(checked)).toEqual(["true", "true", "false"]);
    expect(layers()).toBe("MY,RECOMMENDED");

    toggle("전체 공고");
    await settle();
    expect(layers()).toBe("MY,RECOMMENDED,ALL");

    toggle("내 일정");
    await settle();
    expect(layers()).toBe("RECOMMENDED,ALL");

    toggle("추천 공고");
    await settle();
    const sent = calls.length;
    toggle("전체 공고");
    await settle();
    expect(calls).toHaveLength(sent);
    expect(screen.queryByRole("button", { name: /일정 1개/ })).toBeNull();
  });

  it("하루에 3개까지 보여 주고 나머지는 줄이며, 날짜를 누르면 그날의 전체 목록을 보여 준다", async () => {
    server(() =>
      answerOf(
        event({ date: "2026-12-23", startTime: "14:00", endTime: "15:00", title: "토스 면접" }),
        event({
          date: "2026-12-23",
          startTime: "16:00",
          title: "코테",
          scheduleKind: "CODING_TEST",
        }),
        deadline("MY", { title: "당근 백엔드" }),
        deadline("RECOMMENDED", { title: "네이버 서버", applicationId: null }),
        deadline("ALL", { title: "카카오 서버", applicationId: null }),
      ),
    );
    const list = () => screen.getByRole("region", { name: "12월 23일 (수)" });

    show();
    await settle();
    expect(screen.getByRole("region", { name: "12월 29일 (화)" }).textContent).toContain(
      "일정이 없어요",
    );

    const cell = screen.getByRole("button", { name: "12월 23일 (수), 일정 5개" }).parentElement;
    expect(cell?.textContent).toBe(
      "23" + "14:00 토스 면접" + "16:00 코테" + "당근 백엔드" + "+2개",
    );

    click(/^12월 23일/);

    expect(list().textContent).toContain("일정 5개");
    expect(
      within(list())
        .getAllByRole("link")
        .map((row) => row.textContent),
    ).toEqual([
      "면접토스 면접14:00~15:00, 지원 상세 보기",
      "코딩 테스트코테16:00, 지원 상세 보기",
      "마감당근 백엔드담은 공고 마감, 지원 상세 보기",
      "추천네이버 서버추천 공고 마감, 공고 보기",
      "마감카카오 서버전체 공고 마감, 공고 보기",
    ]);
    expect(screen.getByText("일정은 지원 상세의 진행 단계에서 추가하고 고쳐요.")).toBeTruthy();
  });

  it("시간이 겹치는 일정은 그날 목록에만 표시한다", async () => {
    server(() =>
      answerOf(
        event({ startTime: "14:00", title: "토스 면접", hasOverlap: true }),
        event({ startTime: "18:00", title: "당근 면접", hasOverlap: false }),
        deadline("MY", { date: "2026-12-29", title: "네이버" }),
      ),
    );

    show();
    await settle();

    const list = within(screen.getByRole("region", { name: "12월 29일 (화)" }));
    expect(list.getAllByRole("link").map((row) => row.textContent?.includes("시간 겹침"))).toEqual([
      true,
      false,
      false,
    ]);
    expect(screen.getAllByText("시간 겹침")).toHaveLength(1);
  });

  it("지원이 있는 항목은 지원 상세로, 없는 항목은 공고로 간다(칸과 목록 모두)", async () => {
    server(() =>
      answerOf(
        event({ startTime: "14:00", title: "토스 면접" }),
        deadline("MY", { date: "2026-12-29", title: "당근", applicationId: 8, postingId: 80 }),
        deadline("RECOMMENDED", {
          date: "2026-12-29",
          title: "네이버",
          applicationId: null,
          postingId: 90,
        }),
        deadline("ALL", {
          date: "2026-12-30",
          title: "카카오",
          applicationId: null,
          postingId: 91,
        }),
      ),
    );
    const href = (name: string | RegExp, scope = screen.getByRole("region", { name: "달력" })) =>
      within(scope).getByRole("link", { name }).getAttribute("href");

    show();
    await settle();

    expect(href("14:00 토스 면접")).toBe("/applications/7");
    // 색으로만 구분되는 마감은 이름에 '마감'이나 '추천'이 들어간다.
    expect(href("당근, 담은 공고 마감")).toBe("/applications/8");
    expect(href("네이버, 추천 공고 마감")).toBe("/jobs/90");
    expect(href("카카오, 전체 공고 마감")).toBe("/jobs/91");
    const list = screen.getByRole("region", { name: "12월 29일 (화)" });
    expect(href(/토스 면접/, list)).toBe("/applications/7");
    expect(href(/당근/, list)).toBe("/applications/8");
    expect(href(/네이버/, list)).toBe("/jobs/90");
  });

  it("불러오는 동안과 실패했을 때도 달과 층을 바꿀 수 있고, 일정이 없다고 말하지 않는다", async () => {
    let respond = (): Response | Promise<Response> => answerOf(event({ title: "12월 면접" }));
    server(() => respond());
    const none = () => screen.queryByText("일정이 없어요");
    const loading = () => screen.queryByRole("status", { name: "불러오는 중" });

    show();
    await settle();
    expect(screen.getAllByText("12월 면접")).not.toHaveLength(0);

    // 새 기간을 받는 동안 앞의 항목을 남기지 않는다. 29일부터 1월 2일까지는 두 달의 칸이 겹친다.
    respond = () => new Promise<Response>(() => {});
    click("다음 달");
    await settle();
    expect(loading()).toBeTruthy();
    expect(screen.queryByText("12월 면접")).toBeNull();
    expect(none()).toBeNull();

    respond = () => fail(400, "INVALID_INPUT", "기간이 잘못됐어요.");
    click("다음 달");
    await settle();
    expect(screen.getByText("기간이 잘못됐어요.")).toBeTruthy();
    expect(loading()).toBeNull();
    expect(none()).toBeNull();

    fireEvent.click(screen.getByRole("switch", { name: "전체 공고" }));
    click("다음 달");
    await settle();
    expect(screen.getByRole("heading", { name: "2027년 3월" })).toBeTruthy();

    respond = () => answerOf();
    click("다시 시도");
    await settle();
    expect(screen.queryByRole("button", { name: "다시 시도" })).toBeNull();
    expect(none()).toBeTruthy();
  });

  it("커리어 정보가 없고 추천 공고가 켜져 있으면 달력 카드에 안내를 보여 준다", async () => {
    server();
    const notice = () =>
      within(screen.getByRole("region", { name: "달력" })).queryByText(
        "커리어 정보를 넣으면 볼 수 있어요",
      );

    show({ ...member, careerProfileFilled: false });
    await settle();
    expect(notice()).toBeTruthy();

    fireEvent.click(screen.getByRole("switch", { name: "추천 공고" }));
    expect(notice()).toBeNull();

    cleanup();
    show();
    await settle();
    expect(notice()).toBeNull();
  });

  it("주소의 날짜를 고른 채 열고, 없는 날짜면 오늘을 고른다", async () => {
    server();
    const selected = () => screen.getByRole("button", { pressed: true }).getAttribute("aria-label");
    const cases = [
      ["date=2027-02-03", "2월 3일 (수)"],
      ["date=2026-02-30", "12월 29일 (화)"],
      ["date=2026-13-01", "12월 29일 (화)"],
      ["date=abc", "12월 29일 (화)"],
      ["", "12월 29일 (화)"],
    ];
    for (const [query, label] of cases) {
      search = query;
      show();
      await settle();
      expect(selected()).toBe(label);
      cleanup();
    }
  });

  // Next 는 화면을 지우지 않고 숨겼다가 다시 보여 주므로, 열어 둔 캘린더가 새 주소를 받는다.
  it("열어 둔 캘린더에 다른 날짜로 다시 들어오면 그 날을 고른다", async () => {
    server();
    const selected = () => screen.getByRole("button", { pressed: true }).getAttribute("aria-label");
    let shown = true;
    let update = () => {};
    function Screen() {
      const [, setCount] = useState(0);
      useLayoutEffect(() => {
        update = () => setCount((count) => count + 1);
      }, []);
      return (
        <Activity mode={shown ? "visible" : "hidden"}>
          <CalendarPage />
        </Activity>
      );
    }
    const comeBack = async (query: string) => {
      shown = false;
      search = "";
      await act(async () => update());
      shown = true;
      search = query;
      window.history.replaceState(null, "", `/calendar?${query}`);
      await act(async () => update());
      await settle();
    };

    search = "date=2027-01-01";
    renderPage(
      <LoginPromptProvider>
        <Screen />
      </LoginPromptProvider>,
      member,
    );
    await settle();
    click(/^1월 5일/);

    await comeBack("date=2027-01-01");
    expect(selected()).toMatch(/^1월 1일/);
    click(/^1월 5일/);

    await comeBack("date=2027-01-02");
    expect(selected()).toMatch(/^1월 2일/);
    expect(window.location.search).toBe("");

    await comeBack("");
    expect(selected()).toMatch(/^1월 2일/);
  });
});
